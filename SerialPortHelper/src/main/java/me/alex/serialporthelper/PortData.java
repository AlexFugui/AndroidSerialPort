package me.alex.serialporthelper;

import java.nio.charset.StandardCharsets;

/** 不可变的接收快照。 */
public class PortData {
    private final byte[] commands;
    private volatile String hex;
    private volatile String text;

    public PortData(byte[] commands) {
        this(commands, false);
    }

    private PortData(byte[] bytes, boolean owned) {
        commands = owned ? bytes : bytes.clone();
    }

    static PortData takeOwnership(byte[] bytes) {
        return new PortData(bytes, true);
    }

    public int size() {
        return commands.length;
    }

    public byte[] getCommands() {
        return commands.clone();
    }

    public String getCommandsHex() {
        String value = hex;
        if (value == null) hex = value = DataUtils.encodeHexString(commands);
        return value;
    }

    /** 保留旧接口的 UTF-8 解码行为。 */
    public String getCommandsASCII() {
        String value = text;
        if (value == null) text = value = new String(commands, StandardCharsets.UTF_8);
        return value;
    }
}
