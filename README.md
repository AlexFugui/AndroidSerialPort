# AndroidSerialPort

Android 串口辅助库，使用 Java、JNI 和 POSIX termios。最低支持 Android API 19。设备系统及 SELinux 仍需授予应用访问串口的权限。

## 使用

	dependencyResolutionManagement {
		repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
		repositories {
			mavenCentral()
			maven { url 'https://jitpack.io' }
		}
	}
    
    dependencies {
	        implementation 'com.github.AlexFugui:AndroidSerialPort:V2.0-pre'
	}

## 工具链

- Gradle 8.6、Android Gradle Plugin 8.4.0、JDK 17
- NDK 25.2.9519653、CMake 3.22.1
- CMake 从源码构建 armeabi-v7a、arm64-v8a、x86 和 x86_64
- native ELF 加载段按 16 KB 对齐，目标是同时兼容 4 KB 和 16 KB 页面设备

构建命令

    .\gradlew.bat :SerialPortHelper:assembleRelease :app:assembleDebug

## 使用

在打开串口前注册回调。默认回调运行在 Android 主线程。Release 环境避免记录原始帧内容。

    import java.util.concurrent.Future;

    SerialPortHelper port = new SerialPortHelper(256);
    port.setSphResultCallback(new SphResultCallback() {
        @Override public void onReceiveData(PortData data) {
            byte[] frame = data.getCommands();
            // 处理二进制帧。
        }

        @Override public void onComplete() {
            // 兼容旧 API，表示接收回调已返回。
        }

        @Override public void onDisconnected(Exception error) {
            // 显示断开状态，由业务决定是否重连。
        }
    });

    SerialPortConfig config = new SerialPortConfig();
    config.path = "/dev/ttyS4";
    config.baudRate = 115200;
    config.dataBits = 8;
    config.stopBits = 1;
    config.parity = 'N';
    port.setConfigInfo(config);
    if (!port.openDevice()) throw new IllegalStateException("Could not open serial device");

    byte[] command = DataUtils.decodeHexString("FFAA0100");
    Future<WriteResult> result = port.sendAsync(
            command, SerialPortHelper.DEFAULT_WRITE_TIMEOUT_MS);
    // 在业务后台线程检查 result.get().writtenBytes 和 result.get().errorCode。

    // Activity 或 Service 结束时
    port.setSphResultCallback(null);
    port.close();

驱动接受所有字节不代表设备已处理命令。ACK、CRC、序列号、认证和防重放依设备协议实现。库不会重放断线前的命令。

## 接收模式

- 默认模式按每次 read 返回的数据块回调。串口是字节流，read 边界通常不等于协议包边界。
- new SerialPortHelper(maxSize, true) 按固定长度组帧。
- setFrameDecoder(factory) 可提供 delimiter、长度字段或协议校验解析器。每次连接都会创建独立解析器。

回调队列限制为最多 128 帧和 1 MiB payload。超过上限会关闭会话并通知断开，避免慢消费者导致队列无限增长。高吞吐解析应在后台执行。

PortData 保存不可变快照。getCommands() 返回数组副本。HEX 和 UTF-8 文本按需生成。getCommandsASCII() 为兼容旧接口保留 UTF-8 解码行为。

原有 send(byte[]) 保持同步。主线程建议用 sendAsync(byte[], timeoutMs)，单会话 FIFO 队列最多 16 条，入队时复制命令数据。sendWithResult 返回实际写入长度和 errno。自动重连默认关闭，启用后只重新打开设备，不重放命令。

## 测试和部署说明

gradlew.bat :SerialPortHelper:testDebugUnitTest 运行帧组装、不可变快照、十六进制和输入校验测试。

在 Android 14 x86_64 模拟器用伪串口验证了分片接收、数据回环、部分写超时、空闲读写关闭、断线通知和 1,000 次重复开关。文件描述符从 49 个恢复至 49 个。此结果不能替代 RK3568 Android 11 实机测试。

16 KB 支持还要检查最终 APK 的 ELF 段与 ZIP 对齐，并在 16 KB 页面模拟器或设备测试。
