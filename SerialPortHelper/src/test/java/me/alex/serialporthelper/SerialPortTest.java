package me.alex.serialporthelper;

import org.junit.Test;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.RejectedExecutionException;
import static org.junit.Assert.*;

public class SerialPortTest {
    @Test public void delayedReaderSeesCompleteIndependentFrames() {
        for (int[] lengths : new int[][]{{4,4}, {3,3,2}, {4,2}, {1,7}, {8}}) {
            FixedFrameDecoder decoder = new FixedFrameDecoder(4);
            List<PortData> frames = new ArrayList<>();
            byte value = 1;
            for (int length : lengths) {
                byte[] chunk = new byte[length];
                for (int k = 0; k < length; k++) chunk[k] = value++;
                decoder.accept(chunk, length, frames::add);
                Arrays.fill(chunk, (byte) 0);
            }
            assertEquals((value - 1) / 4, frames.size());
            assertEquals("01020304", frames.get(0).getCommandsHex());
            if (frames.size() > 1) assertEquals("05060708", frames.get(1).getCommandsHex());
        }
    }

    @Test public void randomFragmentationPreservesOrder() {
        Random random = new Random(1234);
        FixedFrameDecoder decoder = new FixedFrameDecoder(17);
        byte[] bytes = new byte[17 * 1000 + 13];
        random.nextBytes(bytes);
        List<PortData> frames = new ArrayList<>();
        for (int pos = 0; pos < bytes.length;) {
            int n = Math.min(bytes.length - pos, random.nextInt(64) + 1);
            decoder.accept(Arrays.copyOfRange(bytes, pos, pos + n), n, frames::add);
            pos += n;
        }
        assertEquals(1000, frames.size());
        for (int i = 0; i < frames.size(); i++) {
            assertArrayEquals(Arrays.copyOfRange(bytes, i * 17, i * 17 + 17), frames.get(i).getCommands());
        }
    }

    @Test public void snapshotDoesNotExposeItsStorage() {
        byte[] source = {65, 66};
        PortData frame = new PortData(source);
        source[0] = 0;
        frame.getCommands()[1] = 0;
        assertEquals("4142", frame.getCommandsHex());
        assertEquals("AB", frame.getCommandsASCII());
        assertEquals(2, frame.size());
    }

    @Test public void allByteValuesRoundTrip() {
        byte[] bytes = new byte[256];
        for (int i = 0; i < bytes.length; i++) bytes[i] = (byte) i;
        assertArrayEquals(bytes, DataUtils.decodeHexString(DataUtils.encodeHexString(bytes)));
        assertThrows(IllegalArgumentException.class, () -> DataUtils.decodeHexString("F"));
        assertThrows(IllegalArgumentException.class, () -> DataUtils.decodeHexString("XX"));
    }

    @Test public void invalidParametersAreRejectedBeforeOpening() {
        assertThrows(IllegalArgumentException.class, () -> new SerialPortHelper(0));
        assertThrows(IllegalArgumentException.class, () -> new SerialPortHelper(65537));
        SerialPortHelper port = new SerialPortHelper(64);
        assertThrows(IllegalArgumentException.class, () -> port.sendWithResult(null, 100));
        assertThrows(IllegalArgumentException.class, () -> port.sendWithResult(new byte[1], 0));
        assertThrows(IllegalArgumentException.class, () -> port.sendWithResult(new byte[1048577], 1));
    }

    @Test public void closeIsIdempotentAndRejectsNewWrites() {
        SerialPortHelper port = new SerialPortHelper(64);
        port.closeDevice();
        port.closeDevice();
        assertFalse(port.isOpenDevice());
        assertEquals(WriteResult.CLOSED, port.sendWithResult(new byte[1], 100).errorCode);
        assertThrows(RejectedExecutionException.class, () -> port.sendAsync(new byte[1], 100));
        assertFalse(new WriteResult(8, 3, 110).isSuccess());
        assertTrue(new WriteResult(8, 8, 0).isSuccess());
    }
}
