package me.alex.androidserialport;

import me.alex.serialporthelper.PortData;

final class LogEntry {
    final long timestamp = System.currentTimeMillis();
    final boolean received;
    final PortData data;
    final String message;

    LogEntry(boolean received, PortData data) {
        this.received = received;
        this.data = data;
        message = null;
    }

    LogEntry(String message) {
        this.message = message;
        received = false;
        data = null;
    }

}
