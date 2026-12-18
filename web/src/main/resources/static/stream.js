'use strict';
function createStateStream({getToken,accept,unauthorized}) {
  let epoch=0, controller=null, connected=false, retryTimer=0, attempts=0, activeToken='';
  function stop() { epoch++; activeToken='';connected=false;clearTimeout(retryTimer);controller?.abort();controller=null; }
  async function connect(turn) {
    if (turn!==epoch || !activeToken || getToken()!==activeToken) return;
    controller=new AbortController();let watchdog;
    const alive=() => { clearTimeout(watchdog);watchdog=setTimeout(()=>controller?.abort(),25_000); };
    try {
      alive();
      const response=await fetch('/api/web-events',{headers:{Authorization:`Bearer ${activeToken}`},signal:controller.signal,cache:'no-store'});
      if (response.status===401) { unauthorized((await response.json()).error);stop();return; }
      if (!response.ok || !response.body || !response.headers.get('Content-Type')?.includes('text/event-stream')) throw new Error('Stream unavailable');
      const reader=response.body.getReader(),decoder=new TextDecoder();let buffer='';
      while(turn===epoch) {
        const {value,done}=await reader.read();if(done)break;alive();
        buffer=(buffer+decoder.decode(value,{stream:true})).replace(/\r\n/g,'\n');if(buffer.length>32*1024*1024)throw new Error('Stream frame too large');
        let boundary;
        while((boundary=buffer.indexOf('\n\n'))>=0) {
          const event=buffer.slice(0,boundary);buffer=buffer.slice(boundary+2);
          const data=event.split('\n').filter(line=>line.startsWith('data:')).map(line=>line.slice(5).trimStart()).join('\n');
          if(data && turn===epoch && getToken()===activeToken) { accept(JSON.parse(data));connected=true;attempts=0; }
        }
      }
    } catch (_) { /* The regular state request remains available during reconnects. */ }
    finally {
      clearTimeout(watchdog);
      if(turn===epoch) {connected=false;retryTimer=setTimeout(()=>connect(turn),Math.min(6000,600*2**Math.min(attempts++,4)));}
    }
  }
  return {stop,get connected(){return connected;},start() {
    if(activeToken===getToken() && controller && !controller.signal.aborted)return;
    stop();activeToken=getToken();if(activeToken)connect(epoch);
  }};
}

/** A short, fixed catch-up deadline prevents a faster model building a playback queue. */
function createStreamProgress() {
  let shown='',target='',deadline=0,lastTick=0,initialized=false;
  return {
    get shown(){return shown;},get target(){return target;},get pending(){return shown!==target;},
    update(text,{animate=false,instant=false}={},now=performance.now()) {
      target=text;
      if(!initialized || instant || !animate || !target.startsWith(shown)) {shown=target;deadline=0;}
      else if(shown!==target && !deadline) {deadline=now+80;lastTick=now;}
      if(shown===target)deadline=0;
      initialized=true;
    },
    advance(now) {
      if(shown===target)return;
      const elapsed=Math.max(0,now-lastTick),remaining=Math.max(1,deadline-lastTick),backlog=target.length-shown.length;
      // Keep the phone's gentle typing cadence for small chunks; accelerate large ones.
      const count=Math.max(1,Math.floor(elapsed/12),Math.ceil(backlog*Math.min(1,elapsed/remaining)));
      let end=now>=deadline?target.length:Math.min(target.length,shown.length+count);
      if(end<target.length && /[\uD800-\uDBFF]/.test(target.charAt(end-1)) && /[\uDC00-\uDFFF]/.test(target.charAt(end)))end++;
      shown=target.slice(0,end);lastTick=now;if(shown===target)deadline=0;
    }
  };
}

/** Stable message nodes retain expanded reasoning, charts, selection and media playback. */
function createLiveMessages(element,rich) {
  const rows=new Map(),slots=new Set(),sourceHtml=new WeakMap();let sessionKey='',frame=0,follow=true;
  element.addEventListener('scroll',()=>follow=element.scrollHeight-element.scrollTop-element.clientHeight<110,{passive:true});
  const scroll=()=>{if(follow)element.scrollTop=element.scrollHeight;};
  function patch(parent,html,streaming) {
    const template=document.createElement('template');template.innerHTML=html;
    const next=[...template.content.childNodes];
    next.forEach((candidate,index)=>{
      const previous=parent.childNodes[index],source=candidate.nodeType===1 ? candidate.outerHTML : candidate.textContent;
      if(previous && sourceHtml.get(previous)===source)return;
      if(previous) {rich.release(previous);previous.replaceWith(candidate);} else parent.append(candidate);
      sourceHtml.set(candidate,source);if(candidate.nodeType===1)rich.hydrate(candidate,{streaming,onResize:scroll});
    });
    while(parent.childNodes.length>next.length) {const last=parent.lastChild;rich.release(last);last.remove();}
    scroll();
  }
  function paint(slot) {
    const text=slot.progress.shown,streaming=slot.streaming || slot.progress.pending;
    if(slot.painted===text && slot.richStreaming===streaming)return;
    slot.painted=text;slot.richStreaming=streaming;
    patch(slot.node,slot.render(text,streaming),streaming);
    slot.node.classList.toggle('stream-fade',streaming && slot.mode==='fade');
    if(!streaming)rich.hydrate(slot.node,{streaming:false,onResize:scroll});
  }
  function updateSlot(slot,text,streaming,mode,instant=false) {
    if(slot.progress.target===text && slot.streaming===streaming && slot.mode===mode && !instant)return;
    const animate=mode!=='fade' && (streaming || slot.streaming || slot.progress.pending);
    slot.progress.update(text,{animate,instant:instant || document.hidden});slot.streaming=streaming;slot.mode=mode;
    paint(slot);
    if(slot.progress.pending && !frame && !document.hidden)frame=requestAnimationFrame(tick);
  }
  function tick(now) {
    frame=0;let pending=false;
    for(const slot of slots) if(slot.progress.pending) {
      slot.progress.advance(now);paint(slot);pending ||= slot.progress.pending;
    }
    if(pending && !document.hidden)frame=requestAnimationFrame(tick);
  }
  document.addEventListener('visibilitychange',()=>{if(!document.hidden && !frame)frame=requestAnimationFrame(tick);});
  function reset() {cancelAnimationFrame(frame);frame=0;rich.release(element);rows.clear();slots.clear();element.replaceChildren();follow=true;}
  const toolTitles = () => ({shell:t('运行命令'),bash:t('运行命令'),execute_command:t('运行命令'),run_command:t('运行命令'),terminal:t('运行命令'),workspace_shell:t('运行命令'),read_file:t('读取文件'),workspace_read_file:t('读取文件'),write_file:t('写入文件'),workspace_write_file:t('写入文件'),edit_file:t('编辑文件'),workspace_edit_file:t('编辑文件'),list_files:t('查看文件'),workspace_list_files:t('查看文件'),web_fetch:t('抓取网页'),browser_fetch:t('抓取网页'),web_search:t('搜索网页'),fetch_url:t('抓取网页'),ask_user:t('询问用户'),todo_write:t('更新计划'),memory:t('记忆')});
  function toolTitle(name){ if(!name) return t('工具'); return toolTitles()[name] || name; }
  function toolPreview(input){
    if(!input) return '';
    let data=input; try{data=JSON.parse(input);}catch{}
    const trim=v=>String(v||'').replace(/\s+/g,' ').trim().slice(0,160);
    if(typeof data==='string') return trim(data);
    if(Array.isArray(data)) return trim(data.join(' '));
    if(data && typeof data==='object'){
      for(const k of ['command','cmd','query','url','path','file_path','file','name','pattern','prompt','description','objective']){
        const v=data[k];
        if(Array.isArray(v) && v.length) return trim(v.join(' '));
        if(typeof v==='string' && v.trim()) return trim(v);
      }
      try{return trim(JSON.stringify(data));}catch{return '';}
    }
    return trim(input);
  }
  return {render(state) {
    const key=`${state.instanceId || ''}:${state.sessionRevision}:${state.conversationId}`;
    if(key!==sessionKey){reset();sessionKey=key;}
    if(!state.messages.length) {
      const html=state.loading ? `<div class="welcome">${esc(t('正在载入对话…'))}</div>` : `<div class="welcome"><div class="welcome-heading"><h1>${esc(t('让想法开始成形'))}</h1></div><p>${esc(t('与手机接续对话，直接附加电脑上的文件。'))}</p></div>`;
      if(element.innerHTML!==html){reset();element.innerHTML=html;}return;
    }
    if(!rows.size)element.replaceChildren();
    const existing=new Set();
    state.messages.forEach((message,index)=>{
      const id=String(message.id || `${message.role}-${index}`);existing.add(id);let row=rows.get(id);
      if(message.role==='tool') {
        if(!row) {
          const article=document.createElement('article');
          article.className='message tool';
          article.innerHTML=`<details class="tool-run"><summary class="tool-run-head"><span class="tool-run-state"></span><span class="tool-run-title"></span><span class="tool-run-preview"></span><svg class="icon chevron" aria-hidden="true"><use href="#i-down"/></svg></summary><div class="tool-run-body"><div class="tool-run-section"><span class="tool-run-label">${esc(t('参数'))}</span><pre class="tool-run-input"></pre></div><div class="tool-run-section tool-run-result"><span class="tool-run-label">${esc(t('输出'))}</span><pre class="tool-run-output"></pre></div></div></details>`;
          row={article,tool:true,sig:''};
          rows.set(id,row);element.append(article);
        }
        const input=message.toolInput || '';
        const output=message.content || '';
        const stateName=message.toolState || (output ? 'done' : (state.running ? 'running' : 'done'));
        const preview=toolPreview(input);
        const sig=`${interfaceLanguage}|${stateName}|${message.toolName || ''}|${preview}|${input}|${output}`;
        if(row.sig!==sig) {
          row.sig=sig;
          const details=row.article.querySelector('.tool-run');
          details.classList.toggle('running',stateName==='running');
          details.classList.toggle('pending',stateName==='pending');
          details.classList.toggle('denied',stateName==='denied');
          const stateEl=row.article.querySelector('.tool-run-state');
          stateEl.innerHTML=stateName==='running'?'<span class="tool-spinner"></span>':stateName==='denied'?`<svg class="icon"><use href="#i-close"/></svg>`:stateName==='pending'?`<svg class="icon"><use href="#i-shield-alert"/></svg>`:`<svg class="icon"><use href="#i-check"/></svg>`;
          stateEl.title=stateName==='running'?t('运行中…'):stateName==='pending'?t('等待审批'):stateName==='denied'?t('已拒绝'):t('已完成');
          row.article.querySelector('.tool-run-title').textContent=toolTitle(message.toolName);
          row.article.querySelector('.tool-run-preview').textContent=stateName==='running'&&!preview?t('运行中…'):stateName==='pending'&&!preview?t('等待审批'):preview;
          row.article.querySelector('.tool-run-input').textContent=input;
          const resultSection=row.article.querySelector('.tool-run-result');
          resultSection.hidden=!output;
          row.article.querySelector('.tool-run-output').textContent=output;
        }
        if(element.children[index]!==row.article)element.insertBefore(row.article,element.children[index] || null);
        return;
      }
      if(!row) {
        const article=document.createElement('article');article.className=`message ${message.role}`;
        article.innerHTML='<div class="message-meta"></div><details class="message-thinking"><summary></summary><div class="thinking-body"></div></details><details class="message-input"><summary></summary><pre></pre></details><div class="body"></div><div class="message-footer"></div>';
        row={article,header:'',body:{node:article.querySelector('.body'),render:rich.body,progress:createStreamProgress()},thinking:{node:article.querySelector('.thinking-body'),render:rich.markdown,progress:createStreamProgress()}};
        const thinkDetails=article.querySelector('.message-thinking');
        thinkDetails.querySelector('summary').addEventListener('click',()=>{thinkDetails.dataset.touched='1';});
        slots.add(row.body);slots.add(row.thinking);rows.set(id,row);element.append(article);
      }
      const header=`${interfaceLanguage}:${state.running}:${index}:${message.role}:${message.id || ''}:${state.assistantName || ''}`;
      if(row.header!==header) {
        row.header=header;
        const role=message.role==='assistant'?(state.assistantName || t('助手')):message.role==='user'?'':t('上下文');
        const buttons=[];
        buttons.push(`<button type="button" class="quiet message-icon-button" data-copy="${index}" title="${esc(t('复制'))}" aria-label="${esc(t('复制'))}">${icon('copy')}</button>`);
        if(message.id && !state.running) {
          buttons.push(`<button type="button" class="quiet message-icon-button" data-branch="${message.id}" title="${esc(t('分支'))}" aria-label="${esc(t('分支'))}">${icon('branch')}</button>`);
          if(message.role==='user') buttons.push(`<button type="button" class="quiet message-icon-button" data-edit-message="${message.id}" title="${esc(t('编辑'))}" aria-label="${esc(t('编辑'))}">${icon('edit')}</button>`);
          if(message.role==='user' || message.role==='assistant') buttons.push(`<button type="button" class="quiet message-icon-button" data-regenerate-message="${message.id}" title="${esc(t('重新生成'))}" aria-label="${esc(t('重新生成'))}">${icon('refresh')}</button>`);
        }
        const controls=`<span class="message-controls">${buttons.join('')}</span>`;
        row.article.querySelector('.message-meta').innerHTML=role?`<strong>${esc(role)}</strong>`:'';
        row.article.querySelector('.message-footer').innerHTML=controls;
        row.article.querySelector('.message-input>summary').textContent=`${message.toolName || ''} · ${t('参数')}`;
      }
      const streaming=(state.generating ?? state.running) && message.role==='assistant' && index===state.messages.length-1;
      const thinkStreaming=streaming && !!message.thinking && !message.content;
      const thinkDetails=row.article.querySelector('.message-thinking');
      thinkDetails.hidden=!message.thinking;
      row.article.querySelector('.message-input').hidden=true;
      row.article.classList.toggle('streaming',streaming);
      if(message.thinking) {
        const label=thinkStreaming?t('思考中…'):t('思考过程');
        const summary=thinkDetails.querySelector('summary');
        if(summary.textContent!==label) summary.textContent=label;
        if(!thinkDetails.dataset.touched) {
          if(thinkStreaming && !thinkDetails.open) thinkDetails.open=true;
          else if(!thinkStreaming && thinkDetails.open) thinkDetails.open=false;
        }
      }
      updateSlot(row.thinking,message.thinking || '',thinkStreaming,state.streamingAnimationMode,!!message.content);
      updateSlot(row.body,message.content || '',streaming,state.streamingAnimationMode);
      if(element.children[index]!==row.article)element.insertBefore(row.article,element.children[index] || null);
    });
    for(const [id,row] of rows)if(!existing.has(id)){rich.release(row.article);if(row.body)slots.delete(row.body);if(row.thinking)slots.delete(row.thinking);row.article.remove();rows.delete(id);}
    scroll();
  }};
}
