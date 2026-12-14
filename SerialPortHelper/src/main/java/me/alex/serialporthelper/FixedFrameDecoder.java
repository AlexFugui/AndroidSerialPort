package me.alex.serialporthelper;

/** 只在所属会话的读线程中使用。 */
final class FixedFrameDecoder implements FrameDecoder {
    private final int size;
    private byte[] pending;
    private int count;

    FixedFrameDecoder(int size) {
        if (size < 1 || size > 65536) throw new IllegalArgumentException("frame size: 1..65536");
        this.size = size;
    }

    @Override public void accept(byte[] bytes, int length, FrameDecoder.Output output) {
        int offset = 0;
        while (offset < length) {
            if (pending == null) pending = new byte[size];
            int n = Math.min(length - offset, size - count);
            System.arraycopy(bytes, offset, pending, count, n);
            offset += n;
            count += n;
            if (count == size) {
                byte[] frame = pending;
                pending = null;
                count = 0;
                output.emit(PortData.takeOwnership(frame));
            }
        }
    }
}
