package in.kvapps.wirelessstart.shared.constant;

public class Constants {
    // Data Layer Paths
    public static final String START_PATH = "/dio/engine_start";
    public static final String STOP_PATH = "/dio/engine_stop";
    public static final String FLIP_FLOP_PATH = "/dio/flip_flop_action";
    public static final String VIBRATE_PATH = "/dio/trigger_vibrate"; // Phone and ESP32 connection completion
    public static final String VEHICLE_NEARBY_EVENT_PATH = "/dio/vehicle_nearby_event"; // Sync messages like Connect, Disconnect, EnteredNearby, etc
    public static final String START_COMMAND_RESULT_PATH = "/dio/start_command_result";
    public static final String TARGET_DEVICE_CONNECTION_STATUS = "/dio/target_device_connection_status";
    public static final String ENGINE_SCHEDULE_PATH = "/dio/schedule_engine_path";
    public static final String SYNC_ENGINE_SCHEDULE_PATH = "/dio/sync_schedule_engine_path";
    public static final String ACTION_RESULT_EVENT_PATH = "/dio/action_result_event";
    public static final String COMMAND_LOG_UPSERT_PATH = "/dio/command_log_upsert_path"; // Send event from watch to phone, triggering CommandLog Entry Insert

    // Common Tags or Shared Extras if needed
    public static final String WEAR_DATA_LAYER_TAG = "DioWearDataLayer";
    public static final String PHONE_DATA_LAYER_TAG = "DioPhoneDataLayer";
    public static final String PHONE_MAIN_ACTIVITY_TAG = "PhoneMainActivity";
    public static final String BLE_DEVICE_SESSION_TAG = "BleDeviceSession";

    // Haptic Types
    public static final String HAPTIC_CONNECT = "CONNECT";
    public static final String HAPTIC_DISCONNECT = "DISCONNECT";

    // Start Command Result Types
    public static final String COMMAND_SUCCESS = "Success";
    public static final String COMMAND_FAILURE = "Failure";
    public static final String COMMAND_SYSTEM_FAILURE = "System_Failure";
    public static final String COMMAND_INITIATED = "Initiated";
    public static final String COMMAND_CONN_TIMED_OUT = "Conn_Timed_Out";
    public static final String COMMAND_OUT_OF_RANGE = "Out_Of_Range";

    // Target Device CONNECTION STATUS Types
    public static final String TARGET_DEVICE_CONNECTED = "TARGET_DEVICE_CONNECTED";
    public static final String TARGET_DEVICE_DISCONNECTED = "TARGET_DEVICE_DISCONNECTED";

    // Notification Ids (Phone)
    public static final int SUMMARY_NOTIFICATION_ID = 999;
    public static final int FOREGROUND_SERVICE_NOTIFICATION_ID = 998;

    // Keys for DataMap
    public static final String KEY_SCHEDULE_EPOCH = "key_schedule_epoch";
    public static final String KEY_SAVED_SCHEDULE_EPOCH = "key_saved_schedule_epoch";

    // Security Command Status
    public static final String SECURITY_COMMAND_FAILURE = "Security_Command_Failure";
}