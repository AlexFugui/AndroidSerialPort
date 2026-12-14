package me.alex.serialporthelper;

public interface SphResultCallback {
    void onReceiveData(PortData data);

    /** 当前接收回调完成，与发送结果或设备 ACK 无关。 */
    void onComplete();

    /** 读失败、解析器异常或接收积压超限时会话已关闭。 */
    default void onDisconnected(Exception reason) {}

    default void onReconnected() {}
}
