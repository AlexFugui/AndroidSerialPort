package me.alex.serialporthelper;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicLong;

public class SphThreads {
    interface FailureListener {
        void failed(Exception error);
    }

    private final SerialPortJNI port;
    private final SphDataProcess processor;
    private final FailureListener onFailure;
    private final Thread readThread;
    private final AtomicLong received;
    private volatile boolean stopped;

    public SphThreads(SerialPortJNI port, SphDataProcess processor) {
        this(port, processor, error -> {
            processor.close();
            port.closePort();
        }, new AtomicLong());
        start();
    }

    SphThreads(SerialPortJNI port, SphDataProcess processor, FailureListener listener, AtomicLong received) {
        this.port = port;
        this.processor = processor;
        onFailure = listener;
        this.received = received;
        readThread = new Thread(new ReadThread(), "SerialPort-Read");
    }

    void start() {
        readThread.start();
    }

    public class ReadThread implements Runnable {
        @Override public void run() {
            try {
                while (!stopped) {
                    byte[] bytes = port.readChecked(processor.getMaxSize());
                    if (bytes == null || stopped) return;
                    received.addAndGet(bytes.length);
                    processor.acceptOwned(bytes);
                }
            } catch (IOException | RuntimeException e) {
                if (!stopped) onFailure.failed(e);
            }
        }
    }

    public void stop() {
        stopped = true;
        processor.close();
        readThread.interrupt();
        port.closePort();
    }
}
