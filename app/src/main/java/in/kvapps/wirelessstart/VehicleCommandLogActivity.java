package in.kvapps.wirelessstart;

import android.os.Bundle;
import android.widget.Button;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import dagger.hilt.android.AndroidEntryPoint;
import in.kvapps.wirelessstart.adapter.CommandLogAdapter;
import in.kvapps.wirelessstart.viewmodel.VehicleCommandLogViewModel;

@AndroidEntryPoint
public class VehicleCommandLogActivity extends AppCompatActivity {
    public static final String EXTRA_MAC_ADDRESS = "extra_mac_address";
    private VehicleCommandLogViewModel viewModel;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_vehicle_command_log);

        String macAddress = getIntent().getStringExtra(EXTRA_MAC_ADDRESS);
        if (macAddress == null || macAddress.isEmpty()) {
            finish();
            return;
        }

        // Setup Toolbar
        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle("Command History");
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }

        // Setup RecyclerView
        RecyclerView recyclerView = findViewById(R.id.recycler_logs);
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        CommandLogAdapter adapter = new CommandLogAdapter();
        recyclerView.setAdapter(adapter);

        // Setup ViewModel & Observers
        TextView tvAvgTimeTaken = findViewById(R.id.tv_avg_time_taken);
        viewModel = new ViewModelProvider(this).get(VehicleCommandLogViewModel.class);

        viewModel.getLogList().observe(this, adapter::setLogs);
        viewModel.getAverageLastTenTimeTaken().observe(this, avgMs -> {
            if (avgMs == null) {
                tvAvgTimeTaken.setText("--");
            } else {
                tvAvgTimeTaken.setText(avgMs + " ms");
            }
        });

        // Clear Logs Button
        Button btnClear = findViewById(R.id.btn_clear_logs);
        btnClear.setOnClickListener(v -> viewModel.clearLogs());
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }
}