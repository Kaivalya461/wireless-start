package in.kvapps.wirelessstart;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import javax.inject.Inject;

import dagger.hilt.android.AndroidEntryPoint;
import in.kvapps.wirelessstart.ble.BleDeviceSession;
import in.kvapps.wirelessstart.ble.BleManager;
import in.kvapps.wirelessstart.enums.AckStatus;
import in.kvapps.wirelessstart.enums.BleCommand;
import in.kvapps.wirelessstart.enums.BleResponseCommand;
import in.kvapps.wirelessstart.util.CommandTestingUtils;
import in.kvapps.wirelessstart.util.VehicleCloudSync;

@AndroidEntryPoint
public class CommandTestingActivity extends AppCompatActivity {
    private static final String TAG = "CommandTestingActivity";
    private static final int MIN_REQUIRED_SLOTS = 3;
    private static final long SLOT_TIMEOUT_MS = 5000L;

    @Inject BleManager bleManager;

    private TextView txtBleStatus;
    private TextView txtConsoleLog;
    private CommandTestAdapter commandAdapter;

    @Nullable private String normalizedMac;
    private int activeRowPosition = RecyclerView.NO_POSITION;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
    @Nullable private Runnable slotTimeoutRunnable;

    private final BleManager.BleListener bleDataListener = (macAddress, rawData) -> {
        String incomingMac = VehicleCloudSync.normalizeMac(macAddress);
        if (normalizedMac != null && !normalizedMac.equals(incomingMac)) {
            return;
        }
        String decoded = rawData != null ? new String(rawData, StandardCharsets.UTF_8).trim() : "";
        String hex = formatHex(rawData);
        String summary = decoded.isEmpty() ? hex : decoded + " [" + hex + "]";

        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            handleIncomingBleData(decoded, summary);
        });
    };

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_command_testing);

        String vehicleName = getIntent().getStringExtra(AccountAccessActivity.EXTRA_VEHICLE_NAME);
        String rawAddress = getIntent().getStringExtra(AccountAccessActivity.EXTRA_DEVICE_ADDRESS);
        normalizedMac = rawAddress != null ? VehicleCloudSync.normalizeMac(rawAddress) : null;

        ImageButton btnBack = findViewById(R.id.btn_back);
        Button btnClearLog = findViewById(R.id.btn_clear_log);
        TextView txtTargetInfo = findViewById(R.id.txt_target_info);
        txtBleStatus = findViewById(R.id.txt_ble_status);
        txtConsoleLog = findViewById(R.id.txt_console_log);
        RecyclerView recyclerCommands = findViewById(R.id.recycler_commands);

        btnBack.setOnClickListener(v -> finish());
        btnClearLog.setOnClickListener(v -> txtConsoleLog.setText(""));
        txtTargetInfo.setText(buildTargetLabel(vehicleName, normalizedMac));

        commandAdapter = new CommandTestAdapter(buildCommandRows(), this::sendCommandRow);
        recyclerCommands.setLayoutManager(new LinearLayoutManager(this));
        recyclerCommands.setAdapter(commandAdapter);

        refreshConnectionStatus();
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (bleManager != null) {
            bleManager.addListener(bleDataListener);
        }
        refreshConnectionStatus();
    }

    @Override
    protected void onStop() {
        cancelSlotTimeout();
        if (bleManager != null) {
            bleManager.removeListener(bleDataListener);
        }
        super.onStop();
    }

    private void refreshConnectionStatus() {
        boolean connected = normalizedMac != null
                && bleManager != null
                && bleManager.isConnected(normalizedMac);
        txtBleStatus.setText(connected ? "Connected" : "Disconnected");
        txtBleStatus.setTextColor(getColor(connected ? R.color.status_connected : R.color.status_disconnected));
    }

    private void handleIncomingBleData(@NonNull String decoded, @NonNull String summary) {
        CommandRow row = getActiveRow();
        int targetPos = activeRowPosition;
        if (row == null) {
            appendLog("RX (unsolicited): " + summary, "RX");
            return;
        }

        if (row.command == BleCommand.GET_ALL_SLOTS) {
            handleSlotNotification(targetPos, row, decoded, summary);
            return;
        }

        BleResponseCommand expectedFollowUp = row.command.getFollowUpResponse();
        if (expectedFollowUp != BleResponseCommand.NONE) {
            if (expectedFollowUp.matches(decoded)) {
                row.followUpReceived = true;
                finishRow(targetPos, row, true, summary);
            } else {
                appendLog("RX (other while awaiting " + expectedFollowUp.getPrefix() + "): " + summary, "RX");
            }
            return;
        }

        if (!row.command.expectsAck()) {
            finishRow(targetPos, row, true, summary);
        } else {
            appendLog("RX (notification): " + summary, "RX");
        }
    }

    private void handleSlotNotification(int position,
                                        @NonNull CommandRow row,
                                        @NonNull String decoded,
                                        @NonNull String summary) {
        if (!isSlotPayload(decoded)) {
            appendLog("RX (other while awaiting slots): " + summary, "RX");
            return;
        }

        row.receivedSlotCount++;
        row.followUpReceived = true;
        appendLog(
                "RX [GET_ALL_SLOTS] slot #" + row.receivedSlotCount + "/" + MIN_REQUIRED_SLOTS + ": " + summary,
                "RX"
        );

        if (row.receivedSlotCount >= MIN_REQUIRED_SLOTS) {
            cancelSlotTimeout();
            finishRow(position, row, true, "Received " + row.receivedSlotCount + " slots (" + summary + ")");
        } else {
            row.lastResponse = "Received " + row.receivedSlotCount + "/" + MIN_REQUIRED_SLOTS + " slots (" + decoded + ")";
            commandAdapter.notifyItemChanged(position);
        }
    }

    private void sendCommandRow(@NonNull CommandRow row, int position) {
        refreshConnectionStatus();
        if (normalizedMac == null || bleManager == null || !bleManager.isConnected(normalizedMac)) {
            failRowImmediately(position, row, "FAIL (OFFLINE)", "Target device is not connected");
            return;
        }

        BleDeviceSession session = bleManager.getSession(normalizedMac);
        if (session == null) {
            failRowImmediately(position, row, "FAIL (NO SESSION)", "Active BleDeviceSession not found");
            return;
        }

        cancelSlotTimeout();
        BleCommand resolved = BleCommand.resolve(row.payload);
        String hexId = String.format(Locale.US, "0x%02X", row.command.getCommandId() & 0xFF);
        byte[] payloadBytes = CommandTestingUtils.encodePayloadForCommand(row.command, row.payload);

        activeRowPosition = position;
        row.resetForSend(resolved, buildAwaitingMessage(row.command));
        commandAdapter.notifyItemChanged(position);
        appendLog(
                "TX [" + hexId + " / " + row.command.name() + "]: " + row.payload + " [" + formatHex(payloadBytes) + "]",
                row.statusText
        );

        if (row.command == BleCommand.GET_ALL_SLOTS) {
            scheduleSlotTimeout(position, row);
        }

        session.sendCommandWithStatus(
                row.command.getCommandId(),
                payloadBytes,
                new BleDeviceSession.AckStatusCallback() {
                    @Override
                    public void onSuccess(AckStatus ackStatus) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            handleAckSuccess(position, row, ackStatus);
                        });
                    }

                    @Override
                    public void onFailure(AckStatus ackStatus) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            handleAckFailure(position, row, ackStatus);
                        });
                    }
                }
        );
    }

    private void handleAckSuccess(int position, @NonNull CommandRow row, @Nullable AckStatus ackStatus) {
        String statusLabel = ackStatus != null ? ackStatus.name() : "SUCCESS";

        if (row.command == BleCommand.GET_ALL_SLOTS) {
            if (row.receivedSlotCount >= MIN_REQUIRED_SLOTS) {
                appendLog("ACK [GET_ALL_SLOTS]: " + statusLabel + " (" + row.receivedSlotCount + " slots received)", "PASS");
            } else {
                row.lastResponse = "ACK: " + statusLabel + " (" + row.receivedSlotCount + "/" + MIN_REQUIRED_SLOTS + " slots)";
                commandAdapter.notifyItemChanged(position);
                appendLog(
                        "ACK [GET_ALL_SLOTS]: " + statusLabel + ", awaiting >= " + MIN_REQUIRED_SLOTS + " slots (have " + row.receivedSlotCount + ")",
                        row.statusText
                );
            }
            return;
        }

        BleResponseCommand expectedFollowUp = row.command.getFollowUpResponse();
        if (expectedFollowUp != BleResponseCommand.NONE) {
            if (row.followUpReceived) {
                appendLog("ACK [" + row.command.name() + "]: " + statusLabel + " (follow-up already received)", "PASS");
            } else {
                row.lastResponse = "ACK: " + statusLabel + " (awaiting " + expectedFollowUp.getPrefix() + ")";
                commandAdapter.notifyItemChanged(position);
                appendLog("ACK [" + row.command.name() + "]: " + statusLabel + ", awaiting " + expectedFollowUp.getPrefix(), row.statusText);
            }
            return;
        }

        finishRow(position, row, true, "ACK: " + statusLabel);
    }

    private void handleAckFailure(int position, @NonNull CommandRow row, @Nullable AckStatus ackStatus) {
        String codeInfo = ackStatus != null
                ? ackStatus.name() + " (0x" + Integer.toHexString(ackStatus.getCode() & 0xFF) + ")"
                : "FAILED/TIMEOUT";

        if (row.followUpReceived) {
            appendLog("ACK note [" + row.command.name() + "]: " + codeInfo + " (follow-up already received)", "PASS");
            return;
        }

        if (!row.command.expectsAck() && row.command.getFollowUpResponse() != BleResponseCommand.NONE) {
            appendLog("No ACK expected for [" + row.command.name() + "]; awaiting " + row.command.getFollowUpResponse().getPrefix(), row.statusText);
            return;
        }

        if (row.command == BleCommand.GET_ALL_SLOTS) {
            cancelSlotTimeout();
        }
        finishRow(position, row, false, "NACK/ERR: " + codeInfo);
    }

    private void scheduleSlotTimeout(int position, @NonNull CommandRow row) {
        slotTimeoutRunnable = () -> {
            if (isFinishing() || isDestroyed()) return;
            if (activeRowPosition == position && row.receivedSlotCount < MIN_REQUIRED_SLOTS) {
                finishRow(
                        position,
                        row,
                        false,
                        "Timed out: received " + row.receivedSlotCount + "/" + MIN_REQUIRED_SLOTS + " slots"
                );
            }
        };
        mainHandler.postDelayed(slotTimeoutRunnable, SLOT_TIMEOUT_MS);
    }

    private void cancelSlotTimeout() {
        if (slotTimeoutRunnable != null) {
            mainHandler.removeCallbacks(slotTimeoutRunnable);
            slotTimeoutRunnable = null;
        }
    }

    private void failRowImmediately(int position,
                                    @NonNull CommandRow row,
                                    @NonNull String statusText,
                                    @NonNull String reason) {
        row.markFailed(statusText, reason);
        commandAdapter.notifyItemChanged(position);
        appendLog(reason + " [" + row.command.name() + "]", statusText);
    }

    private void finishRow(int position, @NonNull CommandRow row, boolean success, @NonNull String responsePayload) {
        if (activeRowPosition == position) {
            activeRowPosition = RecyclerView.NO_POSITION;
        }
        row.complete(success, responsePayload);
        commandAdapter.notifyItemChanged(position);
        appendLog("RX [" + row.command.name() + "]: " + row.lastResponse, row.statusText);
    }

    @Nullable
    private CommandRow getActiveRow() {
        return (activeRowPosition != RecyclerView.NO_POSITION)
                ? commandAdapter.getItem(activeRowPosition)
                : null;
    }

    private void appendLog(@NonNull String message, @NonNull String statusText) {
        String line = "[" + timeFormat.format(new Date()) + "] [" + statusText + "] " + message;
        Log.d(TAG, line);
        String current = txtConsoleLog.getText().toString();
        txtConsoleLog.setText(current.isEmpty() ? line : current + "\n" + line);
    }

    private static boolean isSlotPayload(@NonNull String decoded) {
        return decoded.startsWith("SLOT:") || decoded.startsWith("SLOT_PROVISIONED:");
    }

    @NonNull
    private static String buildTargetLabel(@Nullable String vehicleName, @Nullable String mac) {
        if (vehicleName != null && !vehicleName.isEmpty()) {
            return mac != null ? vehicleName + " (" + mac + ")" : vehicleName;
        }
        return mac != null ? mac : "nRF52 Target";
    }

    @NonNull
    private static String buildAwaitingMessage(@NonNull BleCommand command) {
        if (command == BleCommand.GET_ALL_SLOTS) {
            return "Awaiting >= " + MIN_REQUIRED_SLOTS + " SLOT notifications...";
        }
        BleResponseCommand followUp = command.getFollowUpResponse();
        if (command.expectsAck() && followUp != BleResponseCommand.NONE) {
            return "Awaiting ACK + " + followUp.getPrefix();
        }
        if (command.expectsAck()) {
            return "Awaiting nRF52 ACK...";
        }
        if (followUp != BleResponseCommand.NONE) {
            return "Awaiting " + followUp.getPrefix() + "...";
        }
        return "Sent";
    }

    @NonNull
    private static String formatHex(@Nullable byte[] data) {
        if (data == null || data.length == 0) return "";
        StringBuilder sb = new StringBuilder(data.length * 3);
        for (int i = 0; i < data.length; i++) {
            if (i > 0) sb.append(' ');
            sb.append(String.format(Locale.US, "%02X", data[i] & 0xFF));
        }
        return sb.toString();
    }

    private List<CommandRow> buildCommandRows() {
        long nowSeconds = System.currentTimeMillis() / 1000L;
        long scheduledSeconds = nowSeconds + 60L;

        List<CommandRow> rows = new ArrayList<>();
        rows.add(new CommandRow(BleCommand.TIME_SYNC, "TIME:" + nowSeconds));
        rows.add(new CommandRow(BleCommand.GET_CONFIG, "GET_CONFIG"));
        rows.add(new CommandRow(BleCommand.UNLOCK, "UNLOCK"));
        rows.add(new CommandRow(BleCommand.GET_PWR_STATE, "GET_PWR_STATE"));
        rows.add(new CommandRow(BleCommand.GET_ALL_SLOTS, "GET_ALL_SLOTS"));
        rows.add(new CommandRow(BleCommand.SCHEDULED_RUN, String.valueOf(scheduledSeconds)));
        rows.add(new CommandRow(BleCommand.GET_SCHEDULE, "GET_ENG_SCH"));
        return rows;
    }

    public static class CommandRow {
        public final BleCommand command;
        public String payload;
        public String statusText = "UNTESTED";
        public String lastResponse = "-";
        public long sentAtMs = -1L;
        public long lastLatencyMs = -1L;
        public boolean followUpReceived = false;
        public int receivedSlotCount = 0;
        @Nullable public Boolean isPassed = null;

        CommandRow(BleCommand command, String payload) {
            this.command = command;
            this.payload = payload;
        }

        void resetForSend(@NonNull BleCommand resolved, @NonNull String awaitingMessage) {
            sentAtMs = System.currentTimeMillis();
            lastLatencyMs = -1L;
            followUpReceived = false;
            receivedSlotCount = 0;
            isPassed = null;
            statusText = "SENT (" + resolved.name() + ")";
            lastResponse = awaitingMessage;
        }

        void markFailed(@NonNull String status, @NonNull String reason) {
            lastLatencyMs = -1L;
            isPassed = Boolean.FALSE;
            statusText = status;
            lastResponse = reason;
        }

        void complete(boolean success, @NonNull String responsePayload) {
            if (sentAtMs > 0L) {
                lastLatencyMs = System.currentTimeMillis() - sentAtMs;
            }
            isPassed = success;
            statusText = success ? "PASS" : "FAIL";
            lastResponse = responsePayload + (lastLatencyMs >= 0 ? " (" + lastLatencyMs + " ms)" : "");
        }
    }

    private interface OnSendCommandListener {
        void onSend(@NonNull CommandRow row, int position);
    }

    private static class CommandTestAdapter extends RecyclerView.Adapter<CommandTestAdapter.CommandViewHolder> {
        private final List<CommandRow> items;
        private final OnSendCommandListener sendListener;

        CommandTestAdapter(List<CommandRow> items, OnSendCommandListener sendListener) {
            this.items = items;
            this.sendListener = sendListener;
        }

        @Nullable
        CommandRow getItem(int position) {
            return (position >= 0 && position < items.size()) ? items.get(position) : null;
        }

        @NonNull
        @Override
        public CommandViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_command_test, parent, false);
            return new CommandViewHolder(v, sendListener);
        }

        @Override
        public void onBindViewHolder(@NonNull CommandViewHolder holder, int position) {
            CommandRow row = items.get(position);
            holder.bind(row);
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static class CommandViewHolder extends RecyclerView.ViewHolder {
            final TextView txtCommandHeader;
            final TextView txtStatus;
            final TextView txtResponse;
            final EditText edtPayload;
            final Button btnSend;
            @Nullable CommandRow boundRow;

            CommandViewHolder(@NonNull View itemView, @NonNull OnSendCommandListener sendListener) {
                super(itemView);
                txtCommandHeader = itemView.findViewById(R.id.txt_command_header);
                txtStatus = itemView.findViewById(R.id.txt_command_status);
                txtResponse = itemView.findViewById(R.id.txt_command_response);
                edtPayload = itemView.findViewById(R.id.edt_command_payload);
                btnSend = itemView.findViewById(R.id.btn_send_command);

                edtPayload.addTextChangedListener(new TextWatcher() {
                    @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                    @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                        if (boundRow != null) {
                            boundRow.payload = s.toString();
                        }
                    }
                    @Override public void afterTextChanged(Editable s) {}
                });

                btnSend.setOnClickListener(v -> {
                    int pos = getBindingAdapterPosition();
                    if (pos != RecyclerView.NO_POSITION && boundRow != null) {
                        boundRow.payload = edtPayload.getText().toString();
                        sendListener.onSend(boundRow, pos);
                    }
                });
            }

            void bind(@NonNull CommandRow row) {
                boundRow = null;
                String hexId = String.format(Locale.US, "0x%02X", row.command.getCommandId() & 0xFF);
                txtCommandHeader.setText(hexId + "  •  " + row.command.getDisplayText());

                int statusColorRes = Boolean.TRUE.equals(row.isPassed)
                        ? R.color.success
                        : (Boolean.FALSE.equals(row.isPassed) ? R.color.failure : R.color.accent_blue);
                txtStatus.setTextColor(itemView.getContext().getColor(statusColorRes));
                txtStatus.setText(row.statusText);
                txtResponse.setText("Last RX: " + row.lastResponse);

                if (!row.payload.contentEquals(edtPayload.getText())) {
                    edtPayload.setText(row.payload);
                }
                boundRow = row;
            }
        }
    }
}