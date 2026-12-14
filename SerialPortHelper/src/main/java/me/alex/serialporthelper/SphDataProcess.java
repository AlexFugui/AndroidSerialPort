package me.alex.serialporthelper;

import android.os.Handler;
import android.os.Looper;

import java.util.Arrays;
import java.util.concurrent.RejectedExecutionException;

public class SphDataProcess {
    private static final int MAX_PENDING = 128;
    private static final int MAX_PENDING_BYTES = 1024 * 1024;
    private final int maxSize;
    private final Handler handler;
    private final FrameDecoder.Output output = this::dispatch;
    private volatile FrameDecoder decoder;
    private volatile SphResultCallback callback;
    private int pending;
    private int pendingBytes;
    private boolean closed;

    public SphDataProcess(int maxSize) {
        this(maxSize, Looper.getMainLooper(), null);
    }

    SphDataProcess(int maxSize, Looper looper, FrameDecoder decoder) {
        if (maxSize < 1 || maxSize > 65536) throw new IllegalArgumentException("maxSize: 1..65536");
        this.maxSize = maxSize;
        this.handler = new Handler(looper);
        this.decoder = decoder;
    }

    public void processingRecData(byte[] bytes, int revLen) {
        if (bytes == null || revLen < 0 || revLen > bytes.length) {
            throw new IllegalArgumentException("Invalid received length");
        }
        if (revLen > 0) acceptOwned(Arrays.copyOf(bytes, revLen));
    }

    // JNI 每次返回独立数组，原始模式可直接移交给 PortData。
    void acceptOwned(byte[] bytes) {
        FrameDecoder current = decoder;
        if (current == null) dispatch(PortData.takeOwnership(bytes));
        else current.accept(bytes, bytes.length, output);
    }

    private synchronized void dispatch(PortData frame) {
        SphResultCallback listener = callback;
        if (closed || listener == null) return;
        if (pending >= MAX_PENDING || frame.size() > MAX_PENDING_BYTES - pendingBytes) {
            throw new RejectedExecutionException("Receive queue full");
        }
        pending++;
        pendingBytes += frame.size();
        if (!handler.post(() -> {
            synchronized (this) {
                pending--;
                pendingBytes -= frame.size();
                if (closed || callback != listener) return;
            }
            listener.onReceiveData(frame);
            if (callback == listener) listener.onComplete();
        })) {
            pending--;
            pendingBytes -= frame.size();
            throw new RejectedExecutionException("Callback looper stopped");
        }
    }

    public synchronized void setSphResultCallback(SphResultCallback listener) {
        if (!closed) callback = listener;
    }

    synchronized void close() {
        closed = true;
        callback = null;
        handler.removeCallbacksAndMessages(null);
    }

    public void setRecevieMaxSize(boolean fixed) {
        decoder = fixed ? new FixedFrameDecoder(maxSize) : null;
    }

    /** 保留原有接口，组帧缓冲按需分配。 */
    public void createReadBuff() {}

    public int getMaxSize() {
        return maxSize;
    }
}
