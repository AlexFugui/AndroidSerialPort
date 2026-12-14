package me.alex.serialporthelper;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.IOException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

public class SerialPortHelper implements AutoCloseable {
    public static final int DEFAULT_WRITE_TIMEOUT_MS = 3000;
    private static final String TAG = "SerialPortHelper";

    private final int maxSize;
    private final boolean fixedLength;
    private SerialPortConfig config;
    private SphResultCallback callback;
    private FrameDecoder.Factory decoderFactory;
    private Looper callbackLooper;
    private Handler events;
    private Session session;
    private SphDataProcess draining;
    private long generation;
    private int reconnectDelayMs;
    private int reconnectAttempts;
    private final AtomicLong received = new AtomicLong();
    private final AtomicLong sent = new AtomicLong();

    public SerialPortHelper(int maxSize) { this(maxSize, false); }
    public SerialPortHelper(int maxSize, boolean fixed) { this(maxSize, fixed, new SerialPortConfig()); }

    public SerialPortHelper(int maxSize, boolean fixed, SerialPortConfig config) {
        if (maxSize < 1 || maxSize > 65536) throw new IllegalArgumentException("maxSize: 1..65536");
        this.maxSize = maxSize;
        fixedLength = fixed;
        setConfigInfo(config);
    }

    public synchronized void setSphResultCallback(SphResultCallback listener) {
        callback = listener;
        if (session != null) session.processor.setSphResultCallback(listener);
        if (draining != null) draining.setSphResultCallback(listener);
    }

    public synchronized void setConfigInfo(SerialPortConfig config) {
        if (config == null) throw new IllegalArgumentException("SerialPortConfig is required");
        this.config = config;
    }

    /** 下次打开时生效，null 恢复主线程。 */
    public synchronized void setCallbackLooper(Looper looper) {
        if (session != null) throw new IllegalStateException("Callback looper is fixed for the session");
        callbackLooper = looper;
    }

    /** 自定义解析器优先于定长模式，每次打开创建新实例。 */
    public synchronized void setFrameDecoder(FrameDecoder.Factory factory) {
        if (session != null) throw new IllegalStateException("Close the current session before changing its decoder");
        decoderFactory = factory;
    }

    /** 读取断线后可选重连，默认关闭。旧命令永不自动重放。 */
    public synchronized void setReconnectPolicy(int attempts, int delayMs) {
        if (session != null) throw new IllegalStateException("Set reconnect policy before opening");
        if (attempts < 0 || (attempts > 0 && delayMs < 100)) throw new IllegalArgumentException("Invalid reconnect policy");
        reconnectAttempts = attempts;
        reconnectDelayMs = delayMs;
    }

    public synchronized boolean openDevice(String path, int baudRate) {
        if (session != null) return false;
        if (path == null || path.trim().isEmpty() || baudRate <= 0) {
            throw new IllegalArgumentException("A device path and positive baud rate are required");
        }
        config.path = path;
        config.baudRate = baudRate;
        return openDevice();
    }

    public synchronized boolean openDevice() {
        if (session != null) return false;
        if (config.path == null || config.path.trim().isEmpty()) throw new IllegalArgumentException("Serial port path is required");
        cancelEvents();
        events = new Handler(callbackLooper == null ? Looper.getMainLooper() : callbackLooper);
        return openSession(snapshot());
    }

    private SerialPortConfig snapshot() {
        SerialPortConfig settings = new SerialPortConfig();
        settings.path = config.path;
        settings.baudRate = config.baudRate;
        settings.dataBits = config.dataBits;
        settings.stopBits = config.stopBits;
        settings.parity = config.parity;
        settings.mode = config.mode;
        return settings;
    }

    private boolean openSession(SerialPortConfig settings) {
        FrameDecoder decoder = decoderFactory == null ? null : decoderFactory.create();
        if (decoderFactory != null && decoder == null) throw new IllegalStateException("Missing decoder");
        if (decoder == null && fixedLength) decoder = new FixedFrameDecoder(maxSize);
        Session next = new Session(decoder, settings);
        boolean started = false;
        try {
            if (next.port.openPort(settings.path, settings.baudRate, settings.dataBits, settings.stopBits, settings.parity) != 1) return false;
            if (settings.mode != 0 && next.port.setMode(settings.mode) != 1) return false;
            session = next;
            next.reader.start();
            started = true;
            return true;
        } finally {
            if (!started) {
                session = null;
                next.close();
            }
        }
    }

    private final class Session {
        final SerialPortConfig settings;
        final SerialPortJNI port = new SerialPortJNI();
        final SphDataProcess processor;
        final SphThreads reader;
        final ThreadPoolExecutor writer = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(16), task -> {
                    Thread thread = new Thread(task, "SerialPort-Write");
                    thread.setDaemon(true);
                    return thread;
                });

        Session(FrameDecoder decoder, SerialPortConfig settings) {
            this.settings = settings;
            processor = new SphDataProcess(maxSize, events.getLooper(), decoder);
            processor.setSphResultCallback(callback);
            reader = new SphThreads(port, processor, error -> disconnected(this, error), received);
        }

        WriteResult write(byte[] data, int timeoutMs) {
            WriteResult result = port.writeChecked(data, timeoutMs);
            sent.addAndGet(result.writtenBytes);
            if (result.errorCode != 0 && result.errorCode != 110) {
                disconnected(this, new IOException("Serial write failed, errno=" + result.errorCode));
            }
            return result;
        }

        void close() {
            stopWrites();
            reader.stop();
        }

        void stopWrites() {
            for (Runnable task : writer.shutdownNow()) {
                if (task instanceof Future<?>) ((Future<?>) task).cancel(false);
            }
        }
    }

    private synchronized void disconnected(Session source, Exception reason) {
        if (session != source) return;
        session = null;
        // 读线程已经结束。保留同一 Looper 上先前入队的完整帧，主动关闭仍立即清队列。
        source.stopWrites();
        source.port.closePort();
        draining = source.processor;
        SerialPortConfig settings = source.settings;
        long ticket = generation;
        SphResultCallback listener = callback;
        Handler handler = events;
        if (!handler.post(() -> {
            synchronized (this) {
                if (ticket != generation) return;
                clearDraining();
                if (reason instanceof IOException && reconnectAttempts > 0) {
                    scheduleRetry(ticket, reconnectAttempts, settings);
                }
                if (listener == null || callback != listener) return;
            }
            listener.onDisconnected(reason);
        })) clearDraining();
    }

    private void scheduleRetry(long ticket, int remaining, SerialPortConfig settings) {
        Handler handler = events;
        if (handler == null) return;
        handler.postDelayed(() -> {
            SphResultCallback listener;
            synchronized (this) {
                if (generation != ticket || session != null || reconnectAttempts == 0) return;
                if (!openSession(settings)) {
                    if (remaining > 1) scheduleRetry(ticket, remaining - 1, settings);
                    return;
                }
                listener = callback;
            }
            if (listener != null) listener.onReconnected();
        }, reconnectDelayMs);
    }

    public void send(String hex) { send(DataUtils.decodeHexString(hex)); }
    public void sendHex(String hex) { send(hex); }

    public void send(byte[] commands) {
        WriteResult result = sendWithResult(commands, DEFAULT_WRITE_TIMEOUT_MS);
        if (!result.isSuccess()) Log.w(TAG, "Write failed, code=" + result.errorCode);
    }

    static void validateWrite(byte[] commands, int timeoutMs) {
        if (commands == null || commands.length == 0 || commands.length > 1048576 || timeoutMs <= 0) {
            throw new IllegalArgumentException("Expected 1..1048576 bytes and a positive timeout");
        }
    }

    /** 同步返回实际写入长度和 errno。设备是否执行命令须由协议 ACK 确认。 */
    public WriteResult sendWithResult(byte[] commands, int timeoutMs) {
        validateWrite(commands, timeoutMs);
        Session current;
        synchronized (this) { current = session; }
        return current == null ? new WriteResult(commands.length, 0, WriteResult.CLOSED) : current.write(commands, timeoutMs);
    }

    /** 使用有界 FIFO 队列异步发送，设备关闭或队列已满时立即拒绝。 */
    public synchronized Future<WriteResult> sendAsync(byte[] commands, int timeoutMs) {
        validateWrite(commands, timeoutMs);
        Session current = session;
        if (current == null) throw new RejectedExecutionException("Port closed");
        byte[] snapshot = commands.clone();
        return current.writer.submit(() -> current.write(snapshot, timeoutMs));
    }

    private void clearDraining() {
        if (draining != null) draining.close();
        draining = null;
    }

    private void cancelEvents() {
        generation++;
        clearDraining();
        if (events != null) events.removeCallbacksAndMessages(null);
    }

    public synchronized void closeDevice() {
        cancelEvents();
        Session old = session;
        session = null;
        if (old != null) old.close();
    }

    @Override public void close() { closeDevice(); }

    public synchronized boolean isOpenDevice() { return session != null; }
    public long getReceivedBytes() { return received.get(); }
    public long getWrittenBytes() { return sent.get(); }
}
