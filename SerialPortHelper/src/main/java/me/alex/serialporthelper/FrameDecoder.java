package me.alex.serialporthelper;

/** 每次打开都由 Factory 创建独立解析器。仅在读线程同步调用，禁止跨线程持有 Output。 */
public interface FrameDecoder {
    void accept(byte[] chunk, int length, Output output);

    interface Output {
        void emit(PortData frame);
    }

    interface Factory {
        FrameDecoder create();
    }
}
