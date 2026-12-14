package me.alex.serialporthelper;

/** 驱动接受的字节数，不代表设备已执行指令。 */
public final class WriteResult {
    public static final int CLOSED = -1;
    public final int requestedBytes;
    public final int writtenBytes;
    /** 0 为成功，正数为系统 errno，CLOSED 表示会话已关闭。 */
    public final int errorCode;

    WriteResult(int requestedBytes, int writtenBytes, int errorCode) {
        this.requestedBytes = requestedBytes;
        this.writtenBytes = writtenBytes;
        this.errorCode = errorCode;
    }

    public boolean isSuccess() {
        return errorCode == 0 && requestedBytes == writtenBytes;
    }
}
