package me.alex.androidserialport;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.Spinner;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import me.alex.androidserialport.databinding.ActivityMainBinding;
import me.alex.androidserialport.databinding.PortSettingsBinding;
import me.alex.serialporthelper.DataUtils;
import me.alex.serialporthelper.PortData;
import me.alex.serialporthelper.SerialPortConfig;
import me.alex.serialporthelper.SerialPortFinder;
import me.alex.serialporthelper.SerialPortHelper;
import me.alex.serialporthelper.SphResultCallback;
import me.alex.serialporthelper.WriteResult;

public class MainActivity extends AppCompatActivity {
    private static final int MAX_SEND_BYTES = 4096;
    private static final int MAX_ENTRIES = 300;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final SerialPortConfig config = new SerialPortConfig();
    private SerialPortHelper port;
    private String[] paths = {};
    private boolean scanning;
    private boolean opening;
    private boolean sending;

    private final ArrayDeque<LogEntry> records = new ArrayDeque<>();
    private boolean logPending;
    private long rx;
    private long tx;

    private ActivityMainBinding binding;
    private PortSettingsBinding panel;
    private AlertDialog settingsDialog;
    private AlertDialog devicesDialog;
    private final LogAdapter log = new LogAdapter();
    private boolean wide;

    // 初始化页面和默认串口参数，启动首次扫描。
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        config.path = "";
        config.baudRate = 115200;
        config.parity = 'N';
        wide = getResources().getBoolean(R.bool.wide_screen);
        panel = PortSettingsBinding.inflate(getLayoutInflater(), binding.sidePanel, false);
        setupSettings();
        setupTerminal();
        renderLog();
        scanDevices();
    }

    // 根据屏幕宽度显示配置区，并绑定串口操作按钮。
    private void setupSettings() {
        if (wide) {
            binding.sidePanel.addView(panel.getRoot());
            binding.sidePanel.setVisibility(View.VISIBLE);
            binding.compactPanel.setVisibility(View.GONE);
        }
        panel.etDevicePath.setText(config.path);
        picker(panel.spBaud, new String[]{"1200", "2400", "4800", "9600", "19200", "38400",
                "57600", "115200", "230400", "460800", "500000", "576000", "921600",
                "1000000", "1152000", "1500000", "2000000", "2500000", "3000000",
                "3500000", "4000000"}, Integer.toString(config.baudRate));
        picker(panel.spDataBits, new String[]{"8", "7"}, Integer.toString(config.dataBits));
        picker(panel.spParity, new String[]{"N · 无校验", "E · 偶校验", "O · 奇校验"},
                Character.toString(config.parity));
        picker(panel.spStopBits, new String[]{"1", "2"}, Integer.toString(config.stopBits));
        panel.btnRefresh.setOnClickListener(v -> scanDevices());
        panel.btnDevices.setOnClickListener(v -> choosePath());
        panel.btnOpenClose.setOnClickListener(v -> toggleConnection());
        binding.btnConfig.setOnClickListener(v -> showSettings());
        binding.btnConnect.setOnClickListener(v -> {
            if (port == null && panel.etDevicePath.length() == 0) showSettings();
            else toggleConnection();
        });
    }

    // 填充下拉列表并选中当前参数。
    private void picker(Spinner spinner, String[] options, String selected) {
        ArrayAdapter<String> choices = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, options);
        choices.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(choices);
        for (int i = 0; i < options.length; i++) {
            if (options[i].equals(selected) || options[i].startsWith(selected + " ")) {
                spinner.setSelection(i);
                break;
            }
        }
    }

    // 在窄屏设备上弹出串口配置，关闭时更新参数摘要。
    private void showSettings() {
        if (settingsDialog == null) {
            settingsDialog = new AlertDialog.Builder(this).setView(panel.getRoot()).create();
            settingsDialog.setOnDismissListener(dialog -> {
                if (port == null && !isDestroyed()) {
                    readConfig();
                    updateSummary();
                }
            });
        }
        settingsDialog.show();
    }

    // 在后台扫描串口，去重排序后更新可选设备。
    private void scanDevices() {
        if (scanning || port != null) return;
        scanning = true;
        render();
        worker.execute(() -> {
            String[] devices = new SerialPortFinder().getAllDevicesPath();
            String[] sorted = new TreeSet<>(Arrays.asList(devices)).toArray(new String[0]);
            main.post(() -> {
                if (isDestroyed()) return;
                paths = sorted;
                scanning = false;
                render();
            });
        });
    }

    // 将用户选中的设备路径填入输入框。
    private void choosePath() {
        String[] choices = paths;
        devicesDialog = new AlertDialog.Builder(this).setTitle(R.string.serial_device_list)
                .setItems(choices, (dialog, index) -> {
                    panel.etDevicePath.setText(choices[index]);
                    panel.etDevicePath.setError(null);
                }).show();
    }

    // 从配置面板读取设备路径和通信参数。
    private void readConfig() {
        config.path = panel.etDevicePath.getText().toString().trim();
        config.baudRate = Integer.parseInt(panel.spBaud.getSelectedItem().toString());
        config.dataBits = Integer.parseInt(panel.spDataBits.getSelectedItem().toString());
        config.parity = panel.spParity.getSelectedItem().toString().charAt(0);
        config.stopBits = Integer.parseInt(panel.spStopBits.getSelectedItem().toString());
    }

    // 已连接时关闭串口，未连接时先检查设备路径。
    private void toggleConnection() {
        if (opening) return;
        if (port != null) {
            closePort(R.string.closed);
            return;
        }
        readConfig();
        if (!config.path.matches("/dev/(?:[A-Za-z0-9_-]+/)*[A-Za-z0-9_-][A-Za-z0-9_.-]*")) {
            if (!wide) showSettings();
            panel.etDevicePath.requestFocus();
            panel.etDevicePath.setError(getString(R.string.path_required));
            return;
        }
        if (settingsDialog != null) settingsDialog.dismiss();
        openPort();
    }

    // 注册接收和断线回调，在后台打开串口。
    private void openPort() {
        SerialPortHelper current = new SerialPortHelper(1024, false, config);
        port = current;
        opening = true;
        render();
        current.setSphResultCallback(new SphResultCallback() {
            // 串口库默认在主线程回调，只接收当前连接的数据。
            @Override
            public void onReceiveData(PortData data) {
                if (port != current) return;
                rx += data.size();
                appendLog(new LogEntry(true, data));
            }

            // 单次接收结束，无需额外处理。
            @Override
            public void onComplete() {
            }

            // 设备断开时恢复参数编辑并提示用户。
            @Override
            public void onDisconnected(Exception reason) {
                if (port == current) closePort(R.string.disconnected);
            }
        });
        worker.execute(() -> {
            boolean opened = tryOpen(current);
            main.post(() -> {
                if (port != current) return;
                opening = false;
                if (!opened) {
                    closePort(R.string.open_port_failed);
                    return;
                }
                appendLog(new LogEntry(getString(R.string.opened, summary())));
                render();
            });
        });
    }

    // 将设备打开异常或本地库加载失败统一处理为打开失败。
    private boolean tryOpen(SerialPortHelper current) {
        try {
            return current.openDevice();
        } catch (RuntimeException | LinkageError error) {
            return false;
        }
    }

    // 关闭当前连接并显示关闭原因。
    private void closePort(int message) {
        releasePort();
        appendLog(new LogEntry(getString(message)));
        render();
    }

    // 使旧连接的回调失效并释放设备。
    private void releasePort() {
        SerialPortHelper current = port;
        if (current == null) return;
        port = null;
        sending = false;
        if (opening) {
            // 打开操作持有串口锁，排队关闭可避免退出时阻塞主线程。
            worker.execute(() -> {
                current.setSphResultCallback(null);
                current.closeDevice();
            });
        } else {
            current.setSphResultCallback(null);
            current.closeDevice();
        }
        opening = false;
    }

    // 初始化收发记录列表、显示选项和发送按钮。
    private void setupTerminal() {
        binding.logList.setLayoutManager(new LinearLayoutManager(this));
        binding.logList.setItemAnimator(null);
        binding.logList.setAdapter(log);
        binding.cbFollow.setOnCheckedChangeListener((button, checked) -> follow());
        binding.btnClear.setOnClickListener(v -> clearLog());
        binding.receiveFormat.setOnCheckedChangeListener((group, id) -> updateFormats());
        binding.sendFormat.setOnCheckedChangeListener((group, id) -> updateFormats());
        binding.btnSend.setOnClickListener(v -> send());
        binding.getRoot().addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            // 软键盘挤压可用高度时，优先保留输入框与发送操作。
            float height = (b - t) / getResources().getDisplayMetrics().density;
            binding.header.setVisibility(height < 410 ? View.GONE : View.VISIBLE);
            boolean typing = height < 340 && height + 80 < getResources().getConfiguration().screenHeightDp;
            binding.compactPanel.setVisibility(wide || typing ? View.GONE : View.VISIBLE);
            binding.logPanel.setVisibility(height < 248 ? View.GONE : View.VISIBLE);
        });
    }

    // 按收发各自的 HEX 选项更新显示格式和输入提示。
    private void updateFormats() {
        boolean hex = binding.sendHex.isChecked();
        binding.etSend.setHint(hex ? R.string.send_hint_hex : R.string.send_hint_text);
        binding.etSend.setError(null);
        log.setFormat(binding.receiveHex.isChecked(), hex);
    }

    // 校验输入后在后台发送，写入完成前禁止重复点击。
    private void send() {
        if (port == null || opening || sending) return;
        byte[] payload = buildPayload();
        if (payload == null) return;

        // 每次打开都使用独立实例，避免旧指令误发到新连接。
        SerialPortHelper current = port;
        sending = true;
        binding.btnSend.setEnabled(false);
        worker.execute(() -> {
            WriteResult result = tryWrite(current, payload);
            main.post(() -> {
                if (port == current) handleWriteResult(payload, result);
            });
        });
    }

    // 在工作线程等待写入结果，异常时返回空值。
    private WriteResult tryWrite(SerialPortHelper current, byte[] payload) {
        try {
            return current.sendWithResult(payload, SerialPortHelper.DEFAULT_WRITE_TIMEOUT_MS);
        } catch (RuntimeException | LinkageError error) {
            return null;
        }
    }

    // 按实际写入字节数更新发送记录，并提示未完整发送的情况。
    private void handleWriteResult(byte[] payload, WriteResult result) {
        sending = false;
        binding.btnSend.setEnabled(true);
        if (result == null) {
            appendLog(new LogEntry(getString(R.string.send_failed)));
            return;
        }
        tx += result.writtenBytes;
        if (result.writtenBytes > 0) {
            byte[] written = result.isSuccess() ? payload : Arrays.copyOf(payload, result.writtenBytes);
            appendLog(new LogEntry(false, new PortData(written)));
        }
        if (!result.isSuccess()) {
            appendLog(new LogEntry(getString(R.string.partial,
                    result.writtenBytes, result.requestedBytes, result.errorCode)));
        }
    }

    // 将 Hex 或 ASCII 输入转换为字节，并将自动追加的换行计入长度限制。
    private byte[] buildPayload() {
        String input = binding.etSend.getText().toString();
        int suffix = binding.cbCrlf.isChecked() ? 2 : 0;
        boolean hex = binding.sendHex.isChecked();
        if (hex) input = input.replaceAll("\\s+", "");
        if (input.isEmpty()) {
            binding.etSend.setError(getString(R.string.send_content_required));
            return null;
        }
        if (input.length() > (MAX_SEND_BYTES - suffix) * (hex ? 2 : 1)) {
            binding.etSend.setError(getString(R.string.send_too_large, MAX_SEND_BYTES));
            return null;
        }
        if (!hex && !StandardCharsets.US_ASCII.newEncoder().canEncode(input)) {
            binding.etSend.setError(getString(R.string.invalid_ascii));
            return null;
        }
        byte[] bytes;
        try {
            bytes = hex ? DataUtils.decodeHexString(input) : input.getBytes(StandardCharsets.US_ASCII);
        } catch (IllegalArgumentException error) {
            binding.etSend.setError(getString(R.string.invalid_hex));
            return null;
        }
        if (bytes.length + suffix > MAX_SEND_BYTES) {
            binding.etSend.setError(getString(R.string.send_too_large, MAX_SEND_BYTES));
            return null;
        }
        if (suffix != 0) {
            bytes = Arrays.copyOf(bytes, bytes.length + 2);
            bytes[bytes.length - 2] = '\r';
            bytes[bytes.length - 1] = '\n';
        }
        binding.etSend.setError(null);
        return bytes;
    }

    // 根据扫描和连接状态更新参数面板、状态栏和按钮。
    private void render() {
        boolean editable = port == null;
        boolean connected = !editable && !opening;
        panel.btnRefresh.setEnabled(editable && !scanning);
        panel.btnDevices.setEnabled(editable && !scanning && paths.length > 0);
        if (connected) {
            panel.tvDeviceHint.setText(R.string.config_locked);
        } else if (scanning) {
            panel.tvDeviceHint.setText(R.string.scanning_devices);
        } else {
            panel.tvDeviceHint.setText(paths.length == 0 ? getString(R.string.device_scan_empty_hint)
                    : getString(R.string.devices_found, paths.length));
        }
        panel.etDevicePath.setEnabled(editable);
        panel.spBaud.setEnabled(editable);
        panel.spDataBits.setEnabled(editable);
        panel.spParity.setEnabled(editable);
        panel.spStopBits.setEnabled(editable);
        binding.btnConfig.setEnabled(editable);
        updateSummary();
        binding.tvStatus.setText(opening ? R.string.opening
                : connected ? R.string.status_connected : R.string.status_disconnected);
        binding.viewStatusDot.setSelected(connected);
        setAction(panel.btnOpenClose, connected);
        setAction(binding.btnConnect, connected);
        binding.btnSend.setEnabled(connected && !sending);
    }

    // 只保留最近 300 条记录，每 100 毫秒最多刷新一次列表。
    private void appendLog(LogEntry entry) {
        if (records.size() == MAX_ENTRIES) records.removeFirst();
        records.addLast(entry);
        if (logPending) return;
        logPending = true;
        main.postDelayed(() -> {
            logPending = false;
            renderLog();
        }, 100);
    }

    // 清空收发记录并重置字节计数。
    private void clearLog() {
        records.clear();
        rx = tx = 0;
        renderLog();
    }

    // 更新收发计数、空列表提示和记录列表。
    private void renderLog() {
        binding.tvCounters.setText(getString(R.string.byte_counters, rx, tx));
        binding.emptyLog.setVisibility(records.isEmpty() ? View.VISIBLE : View.GONE);
        log.submitList(new ArrayList<>(records), this::follow);
    }

    // 将设备路径、波特率和帧格式组合为一行摘要。
    private String summary() {
        return config.path + " · " + config.baudRate + " · " + config.dataBits + config.parity + config.stopBits;
    }

    // 在窄屏配置按钮上显示当前串口参数。
    private void updateSummary() {
        binding.btnConfig.setText(config.path.isEmpty() ? getString(R.string.select_port)
                : getString(R.string.connection_settings) + " ›\n" + summary());
    }

    // 同步开关按钮的文字、颜色和可用状态。
    private void setAction(Button button, boolean connected) {
        button.setEnabled(!opening);
        button.setSelected(connected);
        button.setText(opening ? R.string.opening
                : connected ? R.string.close_port : R.string.open_port);
    }

    // 开启跟随时滚动到最新记录。
    private void follow() {
        if (!isDestroyed() && binding.cbFollow.isChecked() && log.getItemCount() > 0) {
            binding.logList.scrollToPosition(log.getItemCount() - 1);
        }
    }

    // 退出时清理待执行的界面任务、串口、工作线程和弹窗。
    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        releasePort();
        worker.shutdown();
        if (devicesDialog != null) devicesDialog.dismiss();
        if (settingsDialog != null) settingsDialog.dismiss();
        binding.logList.setAdapter(null);
        super.onDestroy();
    }
}
