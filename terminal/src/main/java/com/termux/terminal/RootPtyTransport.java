package com.termux.terminal;

import android.os.ParcelFileDescriptor;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * A root shell coupled to a new pseudoterminal.
 *
 * <p>The process is started through the configured {@code su} argv. This class deliberately does not
 * assume that the direct child owns the shell: su implementations may fork a daemon and hand the
 * slave side to a child running as root. Consequently {@link #kill()} first tries the normal
 * session-member SIGKILL path and then closes the master fd, which sends SIGHUP to the foreground
 * process group. A production caller should additionally use a root-side kill for shells that
 * daemonize themselves.</p>
 */
public final class RootPtyTransport implements TerminalTransport {

    private static final String LOG_TAG = "RootPtyTransport";
    private static final int KILL_ROUNDS = 3;

    private final String mShellPath;
    private final String mCwd;
    private final String[] mArgs;
    private final String[] mEnv;

    /** The pid of the direct child. 0 if not started and -1 if finished running. */
    private int mPid;
    private boolean mKilled;

    private ParcelFileDescriptor mTerminalFileDescriptor;
    private InputStream mInputStream;
    private OutputStream mOutputStream;

    public RootPtyTransport(String shellPath, String cwd, String[] args, String[] env) {
        this.mShellPath = shellPath;
        this.mCwd = cwd;
        this.mArgs = args;
        this.mEnv = env;
    }

    @Override
    public void start(int columns, int rows) throws IOException {
        int[] processId = new int[1];
        int terminalFileDescriptor = JNI.createSubprocess(mShellPath, mCwd, mArgs, mEnv, processId, rows, columns);
        if (terminalFileDescriptor < 0) throw new IOException("Failed to start " + mShellPath);

        synchronized (this) {
            mTerminalFileDescriptor = ParcelFileDescriptor.adoptFd(terminalFileDescriptor);
            mPid = processId[0];
            mInputStream = new FileInputStream(mTerminalFileDescriptor.getFileDescriptor());
            mOutputStream = new FileOutputStream(mTerminalFileDescriptor.getFileDescriptor());
            if (mKilled) {
                sendKill();
                closeLocked();
            }
        }
    }

    @Override
    public synchronized InputStream getInputStream() {
        return mInputStream;
    }

    @Override
    public synchronized OutputStream getOutputStream() {
        return mOutputStream;
    }

    /** The direct child pid, or 0/-1 when not started/exited. Used for root-side cleanup. */
    public synchronized int getPid() {
        return mPid;
    }

    @Override
    public synchronized void setWindowSize(int columns, int rows) {
        if (mPid > 0 && mTerminalFileDescriptor != null) {
            JNI.setPtyWindowSize(mTerminalFileDescriptor.getFd(), rows, columns);
        }
    }

    @Override
    public int waitFor() {
        int pid;
        synchronized (this) {
            pid = mPid;
        }
        int exitStatus = JNI.waitFor(pid);
        synchronized (this) {
            mPid = -1;
        }
        return exitStatus;
    }

    @Override
    public synchronized void kill() {
        mKilled = true;
        sendKill();
        // Closing the master side is the only action guaranteed to be permitted to the app UID.
        // It sends SIGHUP to the foreground process group and makes the reader/writer stop.
        closeLocked();
    }

    @Override
    public synchronized void close() {
        closeLocked();
    }

    private void closeLocked() {
        ParcelFileDescriptor fd = mTerminalFileDescriptor;
        if (fd == null) return;
        mTerminalFileDescriptor = null;
        try {
            fd.close();
        } catch (IOException e) {
            Log.w(LOG_TAG, "Failed closing pty: " + e.getMessage());
        }
    }

    /**
     * Try to SIGKILL every process in the child session. This works for proot (same UID) but may
     * fail with EPERM for a root-owned su/shell; the close in {@link #kill()} is the fallback.
     */
    private void sendKill() {
        if (mPid <= 0) return;
        for (int round = 0; round < KILL_ROUNDS; round++) {
            List<Integer> members = liveSessionMembers(mPid);
            if (members.isEmpty()) return;
            for (int pid : members) {
                try {
                    Os.kill(pid, OsConstants.SIGKILL);
                } catch (ErrnoException e) {
                    if (e.errno != OsConstants.ESRCH) {
                        Log.w(LOG_TAG, "Failed sending SIGKILL to " + pid + ": " + e.getMessage());
                    }
                }
            }
        }
    }

    private static List<Integer> liveSessionMembers(int sessionId) {
        List<Integer> members = new ArrayList<>();
        String[] entries = new File("/proc").list();
        if (entries == null) return members;
        for (String entry : entries) {
            if (entry.isEmpty() || !Character.isDigit(entry.charAt(0))) continue;
            String stat;
            try {
                byte[] bytes = Files.readAllBytes(new File("/proc/" + entry + "/stat").toPath());
                stat = new String(bytes, StandardCharsets.UTF_8);
            } catch (IOException | SecurityException e) {
                continue;
            }
            if (isLiveSessionMember(stat, sessionId)) members.add(Integer.parseInt(entry));
        }
        return members;
    }

    static boolean isLiveSessionMember(String stat, int sessionId) {
        int commandEnd = stat.lastIndexOf(')');
        if (commandEnd < 0) return false;
        String[] fields = stat.substring(commandEnd + 1).trim().split(" ");
        if (fields.length < 4) return false;
        try {
            return Integer.parseInt(fields[3]) == sessionId && !fields[0].equals("Z");
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
