package me.alex.androidserialport;

import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import me.alex.androidserialport.databinding.ItemSerialLogBinding;

final class LogAdapter extends ListAdapter<LogEntry, LogAdapter.Row> {
    private final SimpleDateFormat clock = new SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT);
    private boolean receiveHex = true;
    private boolean sendHex = true;

    LogAdapter() {
        super(new DiffUtil.ItemCallback<LogEntry>() {
            @Override public boolean areItemsTheSame(@NonNull LogEntry a, @NonNull LogEntry b) {
                return a == b;
            }
            @Override public boolean areContentsTheSame(@NonNull LogEntry a, @NonNull LogEntry b) {
                // 同一条记录不可变，切换显示格式由 setFormat 单独刷新。
                return true;
            }
        });
    }

    void setFormat(boolean rx, boolean tx) {
        if (receiveHex == rx && sendHex == tx) return;
        receiveHex = rx;
        sendHex = tx;
        notifyItemRangeChanged(0, getItemCount());
    }

    static final class Row extends RecyclerView.ViewHolder {
        final ItemSerialLogBinding binding;

        Row(ItemSerialLogBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }

    @NonNull @Override public Row onCreateViewHolder(@NonNull ViewGroup parent, int type) {
        return new Row(ItemSerialLogBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override public void onBindViewHolder(@NonNull Row holder, int position) {
        LogEntry entry = getItem(position);
        SpannableStringBuilder line = new SpannableStringBuilder();
        color(line, clock.format(new Date(entry.timestamp)) + "  ", 0xff99aecf);
        if (entry.data == null) {
            color(line, "SYS  ", 0xffffca79);
            line.append(entry.message);
        } else {
            boolean hex = entry.received ? receiveHex : sendHex;
            color(line, entry.received ? "RX  " : "TX  ", entry.received ? 0xff5ee6bb : 0xff87bdff);
            if (hex) {
                String value = entry.data.getCommandsHex();
                for (int i = 0; i < value.length(); i += 2) {
                    if (i != 0) line.append(' ');
                    line.append(value, i, i + 2);
                }
            } else {
                // 每个不可打印字节显示一个占位符，切到 Hex 可查看原值。
                for (byte value : entry.data.getCommands()) {
                    int c = value & 0xff;
                    if (c == '\r') line.append("\\r");
                    else if (c == '\n') line.append("\\n");
                    else line.append(c >= 32 && c <= 126 ? (char) c : '·');
                }
            }
            color(line, "  " + entry.data.size() + " B", 0xff99aecf);
        }
        holder.binding.getRoot().setText(line);
    }

    private static void color(SpannableStringBuilder line, String text, int color) {
        int start = line.length();
        line.append(text);
        line.setSpan(new ForegroundColorSpan(color), start, line.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
}
