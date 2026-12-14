package me.alex.serialporthelper;

import java.io.IOException;

public class SerialPortJNI implements AutoCloseable {
    static {
        System.loadLibrary("SerialPortLib");
    }

    private final Object readLock = new Object();
    private final Object writeLock = new Object();
    private volatile long handle;

    public synchronized int openPort(String path, int baudRate, int dataBits, int stopBits, char parity) {
        if (handle != 0 || path == null || path.isEmpty() || path.indexOf('\0') >= 0) return 0;
        handle = nativeOpen(path, baudRate, dataBits, stopBits, parity);
        return handle == 0 ? 0 : 1;
    }

    public synchronized int setMode(int mode) {
        return handle != 0 && nativeMode(handle, mode) ? 1 : 0;
    }

    byte[] readChecked(int size) throws IOException {
        if (size < 1 || size > 65536) throw new IllegalArgumentException("maxSize: 1..65536");
        synchronized (readLock) {
            long current = handle;
            return current == 0 ? null : nativeRead(current, size);
        }
    }

    public byte[] readPort(int maxSize) {
        try {
            return readChecked(maxSize);
        } catch (IOException e) {
            return null;
        }
    }

    public void writePort(byte[] data) {
        writeChecked(data, SerialPortHelper.DEFAULT_WRITE_TIMEOUT_MS);
    }

    WriteResult writeChecked(byte[] data, int timeoutMs) {
        SerialPortHelper.validateWrite(data, timeoutMs);
        synchronized (writeLock) {
            long current = handle;
            if (current == 0) return new WriteResult(data.length, 0, WriteResult.CLOSED);
            long result = nativeWrite(current, data, timeoutMs);
            return new WriteResult(data.length, (int) result, (int) (result >>> 32));
        }
    }

    public synchronized void closePort() {
        long current = handle;
        if (current == 0) return;
        handle = 0;
        // 先唤醒 poll，再等已取得句柄的操作退出。任何 I/O 都不能持有生命周期锁。
        nativeCancel(current);
        synchronized (readLock) {
            synchronized (writeLock) {
                nativeDestroy(current);
            }
        }
    }

    @Override public void close() {
        closePort();
    }

    private static native long nativeOpen(String path, int baud, int bits, int stops, char parity);
    private static native boolean nativeMode(long handle, int mode);
    private static native byte[] nativeRead(long handle, int size) throws IOException;
    private static native long nativeWrite(long handle, byte[] data, int timeoutMs);
    private static native void nativeCancel(long handle);
    private static native void nativeDestroy(long handle);
}
