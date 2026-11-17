package in.kvapps.wirelessstart.adapter;

import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import java.util.List;

import in.kvapps.wirelessstart.R;

public class ScannedDeviceAdapter extends BaseAdapter {
    private final Context context;
    private final List<BluetoothDevice> devices;

    public ScannedDeviceAdapter(Context context, List<BluetoothDevice> devices) {
        this.context = context;
        this.devices = devices;
    }

    @Override
    public int getCount() {
        return devices.size();
    }

    @Override
    public Object getItem(int position) {
        return devices.get(position);
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        if (convertView == null) {
            convertView = LayoutInflater.from(context).inflate(R.layout.item_scanned_device, parent, false);
        }

        BluetoothDevice device = devices.get(position);
        TextView nameView = convertView.findViewById(R.id.text_device_name);
        TextView macView = convertView.findViewById(R.id.text_device_mac);

        try {
            String name = device.getName();
            nameView.setText(name != null && !name.isEmpty() ? name : "Unknown Device");
            macView.setText(device.getAddress());
        } catch (SecurityException e) {
            nameView.setText("Protected Device");
            macView.setText(device.getAddress());
        }

        return convertView;
    }
}