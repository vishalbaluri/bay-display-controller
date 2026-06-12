package com.example.baywindow;

// ─────────────────────────────────────────────────────────────────────────────
//  MainActivity.java
//
//  PURPOSE:
//    This is the main screen of the "Bay Window" app.
//    It lets the user:
//      1. Connect their phone to a Wi-Fi network (usually an ESP32 device's hotspot)
//      2. Send display data (bay number, loco number, schedule, scroll messages)
//         to a P10 LED matrix board controlled by an ESP32 microcontroller
//      3. Control the brightness of the LED board
//      4. Save/manage Wi-Fi device credentials for quick reconnection
//
//  HOW IT COMMUNICATES:
//    It sends HTTP requests to the ESP32 at a fixed local IP: http://192.168.4.1
//    The ESP32 hosts a tiny web server that listens for commands.
//
//  SCREEN LAYOUT (approximate):
//    ┌──────────────────────────────────────┐
//    │  Bay | Loco | Schedule (Row 1)        │
//    │  Row 2 input fields + spinner         │
//    │  Row 3 input fields + spinner         │
//    │  Scroll messages (collapsible)        │
//    │  Scroll type + Speed spinners         │
//    │  Brightness slider                    │
//    │  Saved Wi-Fi spinner                  │
//    │  [Send] [Clear] [Wi-Fi] [Connect+Save]│
//    │  Status indicator (green/red dot)     │
//    └──────────────────────────────────────┘
// ─────────────────────────────────────────────────────────────────────────────

import static android.content.ContentValues.TAG;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.content.Intent;
import android.location.LocationManager;
import android.provider.Settings;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.net.wifi.WifiNetworkSpecifier;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import android.util.Log;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;




public class MainActivity extends AppCompatActivity {

    // ─────────────────────────────────────────────────────────────────────────
    //  CONSTANTS
    // ─────────────────────────────────────────────────────────────────────────

    /** Key for the SharedPreferences file where all app settings are stored. */
    private static final String PREFS = "P10";

    /** Key inside SharedPreferences where the list of saved Wi-Fi devices is stored as JSON. */
    private static final String WIFI_PREF_KEY = "saved_devices";

    /**
     * The fixed IP address of the ESP32 when it is in Access Point (hotspot) mode.
     * All HTTP requests go to this address.
     */
    private static final String ESP_HOST = "http://192.168.4.1";

    /** Options for the "Schedule" (SCH) spinner in Row 2 and Row 3. */
    private static final String[] SCH_OPTIONS = {"TRI", "Y10", " M1"," IA"," IB"," IC"};

    /**
     * Maximum time (in milliseconds) to wait for a Wi-Fi connection before giving up.
     * 10,000 ms = 10 seconds.
     */
    private static final int WIFI_CONNECT_TIMEOUT_MS = 6_000;


    // ─────────────────────────────────────────────────────────────────────────
    //  NETWORKING & BACKGROUND TASK HELPERS
    // ─────────────────────────────────────────────────────────────────────────

    /** OkHttpClient is used to send all HTTP requests to the ESP32. */
    private final OkHttpClient http = new OkHttpClient();

    /**
     * Handler is used to schedule tasks on the main (UI) thread.
     * Used here to:
     *   - Periodically check whether the ESP32 is online (every 3 seconds)
     *   - Enforce the Wi-Fi connection timeout
     */
    private final Handler handler = new Handler(Looper.getMainLooper());


    // ─────────────────────────────────────────────────────────────────────────
    //  UI REFERENCES — Row 1 (fixed labels)
    // ─────────────────────────────────────────────────────────────────────────

    /** TextViews for Row 1: Bay number, Loco number, and Schedule. */
    private TextView bay, loco, sch;


    // ─────────────────────────────────────────────────────────────────────────
    //  UI REFERENCES — Row 2 & Row 3 (editable fields)
    // ─────────────────────────────────────────────────────────────────────────

    /** Row 2: two text fields and a schedule spinner. */
    private EditText edR2C1, edR2C2;

    /** Row 3: two text fields and a schedule spinner. */
    private EditText edR3C1, edR3C2;

    /** Schedule spinners for Row 2 and Row 3. */
    private Spinner spR2C3, spR3C3;


    // ─────────────────────────────────────────────────────────────────────────
    //  UI REFERENCES — Scroll Messages (msg1–msg5)
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Checkboxes: msg1–msg5 are optional messages.
     * The user ticks a checkbox to include that message in the scroll.
     */
    private CheckBox cbMsg1, cbMsg2, cbMsg3, cbMsg4, cbMsg5;

    /** EditText fields where the user types optional messages 1–5. */
    private EditText edMsg1, edMsg2, edMsg3, edMsg4, edMsg5;

    /**
     * A collapsible container (LinearLayout) that wraps msg2–msg5.
     * Tapping the toggle arrow (▼/▲) shows or hides this section.
     */
    private LinearLayout layoutMsg2To5;


    // ─────────────────────────────────────────────────────────────────────────
    //  UI REFERENCES — Scroll & Speed Controls
    // ─────────────────────────────────────────────────────────────────────────

    /** Spinner to choose scroll direction: NONE, LEFT, or RIGHT. */
    private Spinner spScrollType;

    /** Spinner to choose scroll speed: NONE, SLOW, MEDIUM, or FAST. */
    private Spinner spSpeed;


    // ─────────────────────────────────────────────────────────────────────────
    //  UI REFERENCES — Wi-Fi / Status
    // ─────────────────────────────────────────────────────────────────────────

    /** Dropdown (spinner) showing the list of previously saved Wi-Fi devices. */
    private Spinner spSavedDevices;

    /**
     * Status icon (ImageView) shown on screen:
     *   GREEN = ESP32 is reachable and responding
     *   RED   = ESP32 is not reachable
     */
    private ImageView imgStatus;


    // ─────────────────────────────────────────────────────────────────────────
    //  SAVED WI-FI DEVICES — In-memory lists
    // ─────────────────────────────────────────────────────────────────────────

    /** Ordered list of saved Wi-Fi device SSIDs (network names). */
    private final ArrayList<String> savedDeviceNames = new ArrayList<>();

    /**
     * Maps each SSID to its saved password.
     */
    private final HashMap<String, String> savedDevicePasswords = new HashMap<>();

    /** Adapter that connects savedDeviceNames to the spSavedDevices spinner on screen. */
    private ArrayAdapter<String> savedDeviceAdapter;


    // ─────────────────────────────────────────────────────────────────────────
    //  WI-FI CONNECTION STATE
    // ─────────────────────────────────────────────────────────────────────────

    /** SSID of the Wi-Fi network the phone is currently connected to. Empty string = not connected. */
    private String currentConnectedSsid = "";

    /**
     * Tracks the last SSID for which a "Connected to X" toast was shown.
     * Prevents the same toast from being shown repeatedly on every onResume().
     */
    private String lastToastSsid = "";

    /**
     * Tracks the last SSID for which a "not saved, tap to add" hint was shown.
     * Prevents the same hint from appearing repeatedly.
     */
    private String lastNotSavedHintSsid = "";

    /** True while a Wi-Fi connection attempt is in progress. */
    private boolean isWifiConnecting = false;

    /**
     * The active network callback for the current Wi-Fi connection.
     * Must be kept alive while connected — unregistering it drops the connection.
     * Set to null when not connected.
     */
    private ConnectivityManager.NetworkCallback activeWifiCallback;

    /**
     * A delayed task that fires if a Wi-Fi connection hasn't succeeded
     * within WIFI_CONNECT_TIMEOUT_MS milliseconds.
     */
    private Runnable wifiConnectTimeoutRunnable;


    // ─────────────────────────────────────────────────────────────────────────
    //  SPINNER INTERACTION FLAGS
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * True on the very first load so the spinner's onItemSelected doesn't
     * trigger a connection attempt as soon as the list is populated.
     */
    private boolean isFirstSpinnerLoad = true;

    /**
     * Temporarily set to true while we are programmatically populating the
     * saved-device spinner, so item-selected events are ignored.
     */
    private boolean suppressSpinnerSelection = false;


    // ─────────────────────────────────────────────────────────────────────────
    //  BACKGROUND STATUS CHECKER
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * A repeating task (Runnable) that pings the ESP32 every 3 seconds
     * to check whether it is online. The result turns imgStatus green or red.
     * It is started in onCreate() and stopped in onDestroy().
     */
    private final Runnable statusChecker = new Runnable() {
        @Override
        public void run() {
            checkEspStatus();                          // ping the ESP32
            handler.postDelayed(this, 3000);  // schedule next check in 3 s
        }
    };


    // =========================================================================
    //  LIFECYCLE — ACTIVITY CREATION
    // =========================================================================

    /**
     * Called once when the activity is first created.
     * This method:
     *   1. Sets up the UI layout
     *   2. Links all XML views to Java variables
     *   3. Configures spinners, input filters, and button listeners
     *   4. Loads previously saved text and Wi-Fi devices from storage
     *   5. Starts the periodic ESP32 status checker
     */
    @SuppressLint("MissingInflatedId")
    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {

        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);               // draws behind system bars
        setContentView(R.layout.activity_main); // load the XML layout

        // Ask the user for Wi-Fi / location permissions if not yet granted
        requestPermissions();

        // ── Bind views ───────────────────────────────────────────────────────
        bindViews();

        // ── Set up spinners for Row 2 / Row 3 schedule ───────────────────────
        setupScheduleSpinners();

        // ── Set up scroll type / speed spinners ──────────────────────────────
        setupScrollSpeedSpinners();

        // ── Apply input filters to the text fields in Row 2 & Row 3 ─────────
        applyInputFilters();

        // ── Set up the collapsible messages section (msg2–msg5) ─────────────
        setupCollapsibleMessages();

        // ── Set up the saved Wi-Fi device spinner ────────────────────────────
        initializeSavedWifiSpinner();

        // ── Load saved devices from storage into the spinner ─────────────────
        loadSavedWifiDevices();

        // ── Restore previously typed text into fields ────────────────────────
        loadSavedText();

        // ── Wire up buttons ──────────────────────────────────────────────────
        setupButtons();

        // ── Start pinging the ESP32 for status (begins after a 1-second delay)
        handler.postDelayed(statusChecker, 1000);
    }

    /**
     * Finds every XML view by its ID and assigns it to the corresponding field.
     * This must be called after setContentView().
     */
    private void bindViews() {
        bay  = findViewById(R.id.bay);
        loco = findViewById(R.id.loco);
        sch  = findViewById(R.id.sch);

        edR2C1 = findViewById(R.id.edR2C1);
        edR2C2 = findViewById(R.id.edR2C2);
        edR3C1 = findViewById(R.id.edR3C1);
        edR3C2 = findViewById(R.id.edR3C2);

        spR2C3 = findViewById(R.id.spR2C3);
        spR3C3 = findViewById(R.id.spR3C3);

        cbMsg1 = findViewById(R.id.cbMsg1);
        cbMsg2 = findViewById(R.id.cbMsg2);
        cbMsg3 = findViewById(R.id.cbMsg3);
        cbMsg4 = findViewById(R.id.cbMsg4);
        cbMsg5 = findViewById(R.id.cbMsg5);
        edMsg1 = findViewById(R.id.edMsg1);
        edMsg2 = findViewById(R.id.edMsg2);
        edMsg3 = findViewById(R.id.edMsg3);
        edMsg4 = findViewById(R.id.edMsg4);
        edMsg5 = findViewById(R.id.edMsg5);

        layoutMsg2To5 = findViewById(R.id.layoutMsg2To5);

        spScrollType   = findViewById(R.id.spScrollType);
        spSpeed        = findViewById(R.id.spSpeed);
        spSavedDevices = findViewById(R.id.spSavedDevices);
        imgStatus      = findViewById(R.id.imgStatus);
    }

    /**
     * Wires button click listeners for the four main action buttons.
     */
    private void setupButtons() {
        Button btnConnectSaveWifi = findViewById(R.id.btnConnectSaveWifi);
        Button btnWifiConfig      = findViewById(R.id.btnWifiConfig);
        Button btnSend            = findViewById(R.id.btnSend);
        Button btnClear           = findViewById(R.id.btnClear);

        // Send: save current field values, then transmit them to the ESP32
        btnSend.setOnClickListener(v -> {
            saveText();
            sendToEsp();
        });

        // Wi-Fi Config: open dialog to update ESP32's own Wi-Fi credentials
        btnWifiConfig.setOnClickListener(v -> showSettingsDialog());

        // Connect & Save: scan for nearby Wi-Fi, choose one, and save its credentials
        btnConnectSaveWifi.setOnClickListener(v -> showConnectAndSaveDialog());

        // Clear: tell the ESP32 to blank/clear its display
        btnClear.setOnClickListener(v -> clearEsp32());
    }

    /**
     * Populates the schedule spinners for Row 2 and Row 3 with the SCH_OPTIONS values
     * (e.g. "TRI", "Y10", "M1").
     */
    private void setupScheduleSpinners() {
        ArrayAdapter<String> schAdapter = new ArrayAdapter<>(this, R.layout.spinner_item, SCH_OPTIONS);
        schAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spR2C3.setAdapter(schAdapter);
        spR3C3.setAdapter(schAdapter);
    }

    /**
     * Populates the scroll-type and speed spinners with their fixed options.
     */
    private void setupScrollSpeedSpinners() {
        spScrollType.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item,
                new String[]{"NONE", "LEFT"}));

        spSpeed.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item,
                new String[]{"NONE", "SLOW", "MEDIUM", "FAST"}));
    }

    /**
     * Applies two filters to the edR2C2 and edR3C2 text fields:
     *   1. Only letters, digits, and spaces are allowed (no special characters).
     *   2. Maximum 5 characters.
     * If the user tries to type a special character, a toast message appears.
     */
    private void applyInputFilters() {
        InputFilter noSpecialCharFilter = (source, start, end, dest, dstart, dend) -> {
            for (int i = start; i < end; i++) {
                char c = source.charAt(i);
                if (!Character.isLetterOrDigit(c) && !Character.isSpaceChar(c)) {
                    Toast.makeText(MainActivity.this,
                            "No special characters allowed", Toast.LENGTH_SHORT).show();
                    return ""; // reject the character
                }
            }
            return null; // accept the character(s)
        };

        InputFilter[] filters = new InputFilter[]{
                noSpecialCharFilter,
                new InputFilter.LengthFilter(5)
        };

        edR2C2.setFilters(filters);
        edR3C2.setFilters(filters);
    }

    /**
     * Hides the msg2–msg5 section by default.
     * Tapping the toggle arrow (tvToggleMessages) shows or hides the section.
     */
    private void setupCollapsibleMessages() {
        TextView tvToggleMessages = findViewById(R.id.tvToggleMessages);
        layoutMsg2To5.setVisibility(View.GONE); // start hidden

        tvToggleMessages.setOnClickListener(v -> {
            if (layoutMsg2To5.getVisibility() == View.VISIBLE) {
                layoutMsg2To5.setVisibility(View.GONE);
                tvToggleMessages.setText("⌄"); // arrow pointing down = "tap to expand"
            } else {
                layoutMsg2To5.setVisibility(View.VISIBLE);
                tvToggleMessages.setText("⌃"); // arrow pointing up = "tap to collapse"
            }
        });
    }


    // =========================================================================
    //  LIFECYCLE — RESUME & PAUSE
    // =========================================================================

    /**
     * Called whenever the activity comes back to the foreground
     * (e.g. after the user navigates away and returns).
     * Used here to:
     *   - Refresh which Wi-Fi the phone is connected to
     *   - Show a "Connected to X" toast if the network changed
     *   - Suggest saving the current network if it is not yet in our saved list
     */
    @Override
    protected void onResume() {
        super.onResume();

        // Wait 1.5 seconds to allow the system Wi-Fi state to settle
        handler.postDelayed(() -> {

            currentConnectedSsid = getCurrentConnectedSsid();

            if (!currentConnectedSsid.isEmpty()) {

                // Only toast if we haven't already told the user about this network
                if (!currentConnectedSsid.equals(lastToastSsid)) {
                    Toast.makeText(this,
                            "Connected to " + currentConnectedSsid, Toast.LENGTH_SHORT).show();
                    lastToastSsid = currentConnectedSsid;
                }

                // If this Wi-Fi is not in our saved list, suggest the user saves it
                if (!isWifiAlreadySaved(currentConnectedSsid)) {
                    String hintKey = normalizeSsid(currentConnectedSsid);
                    if (!hintKey.isEmpty() && !hintKey.equals(lastNotSavedHintSsid)) {
                        Toast.makeText(this,
                                "Tap Connect & save device to add this network.",
                                Toast.LENGTH_LONG).show();
                        lastNotSavedHintSsid = hintKey;
                    }
                }
            }

            savedDeviceAdapter.notifyDataSetChanged(); // refresh the spinner display

        }, 1500);
    }

    /**
     * Called when the activity moves to the background.
     * Saves all text field and checkbox values so they are restored on next launch.
     */
    @Override
    protected void onPause() {
        saveText();
        super.onPause();
    }

    /**
     * Called when the activity is fully closed/destroyed.
     * Cancels any active Wi-Fi connection attempt and stops the status checker.
     */
    @Override
    protected void onDestroy() {
        cancelActiveWifiConnect();
        handler.removeCallbacks(statusChecker);
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }


    // =========================================================================
    //  SECTION 1 — SENDING DATA TO THE ESP32
    // =========================================================================

    /**
     * Reads all input fields and sends the display data to the ESP32 via HTTP POST.
     * Body format: key1=value1&key2=value2&...  (URL-encoded form data)
     * Fields sent:
     *   - line1: bay + loco + sch (Row 1 — fixed labels)
     *   - line2: edR2C1 + edR2C2 + spR2C3 (Row 2)
     *   - line3: edR3C1 + edR3C2 + spR3C3 (Row 3)
     *   - scroll: scroll direction (NONE / LEFT / RIGHT)
     *   - speed:  scroll speed (NONE / SLOW / MEDIUM / FAST)
     *   - msg1:   fixed scroll message (always included)
     *   - msg2–5: optional messages, included only if their checkbox is ticked
     * On success: imgStatus turns GREEN, text is saved locally.
     * On failure: imgStatus turns RED, a toast is shown.
     */
    private void sendToEsp() {

        // Collect values from all input widgets
        String scroll = spScrollType.getSelectedItem() == null ? "NONE"
                : spScrollType.getSelectedItem().toString();

        String speed = spSpeed.getSelectedItem() == null ? "NONE"
                : spSpeed.getSelectedItem().toString();

        String line1 = bay.getText() + " " + loco.getText() + " " + sch.getText();
        String line2 = edR2C1.getText() + " " + edR2C2.getText() + " " + spR2C3.getSelectedItem();
        String line3 = edR3C1.getText() + " " + edR3C2.getText() + " " + spR3C3.getSelectedItem();

        // Build URL-encoded body string
        StringBuilder data = new StringBuilder();
        appendParam(data, "line1",  line1);
        appendParam(data, "line2",  line2);
        appendParam(data, "line3",  line3);
        appendParam(data, "scroll", scroll);
        appendParam(data, "speed",  speed);
        // Optional messages — only include if the user has ticked the checkbox
        if (cbMsg1.isChecked()) appendParam(data, "msg1", edMsg1.getText().toString());
        if (cbMsg2.isChecked()) appendParam(data, "msg2", edMsg2.getText().toString());
        if (cbMsg3.isChecked()) appendParam(data, "msg3", edMsg3.getText().toString());
        if (cbMsg4.isChecked()) appendParam(data, "msg4", edMsg4.getText().toString());
        if (cbMsg5.isChecked()) appendParam(data, "msg5", edMsg5.getText().toString());

        // Send via HTTP POST
        post(data.toString(), new Callback() {

            @Override
            public void onFailure(@NonNull Call call, @NonNull IOException e) {
                runOnUiThread(() -> {
                    imgStatus.setColorFilter(Color.RED);
                    Toast.makeText(MainActivity.this, "Send failed", Toast.LENGTH_SHORT).show();
                });
            }

            @Override
            public void onResponse(@NonNull Call call, @NonNull Response response) {
                runOnUiThread(() -> {
                    if (response.isSuccessful()) {
                        imgStatus.setColorFilter(Color.GREEN);
                        saveText(); // persist the input so it survives app restarts
                        Toast.makeText(MainActivity.this, "Sent", Toast.LENGTH_SHORT).show();
                    } else {
                        imgStatus.setColorFilter(Color.RED);
                    }
                });
            }
        });
    }

    /**
     * Tells the ESP32 to clear/blank its display.
     */
    private void clearEsp32() {
        Request request = new Request.Builder()
                .url(ESP_HOST + "/clear")
                .build();

        http.newCall(request).enqueue(new Callback() {

            @Override
            public void onFailure(@NonNull Call call, @NonNull IOException e) {
                runOnUiThread(() ->
                        Toast.makeText(MainActivity.this,
                                "Device not reachable", Toast.LENGTH_SHORT).show());
            }

            @Override
            public void onResponse(@NonNull Call call, @NonNull Response response) {
                runOnUiThread(() ->
                        Toast.makeText(MainActivity.this,
                                response.isSuccessful() ? "Cleared" : "Clear Error",
                                Toast.LENGTH_SHORT).show());
            }
        });
    }

    /**
     * Pings the ESP32 to check if it is online.
     * Result updates the status icon color:
     *   GREEN = device responded successfully
     *   RED   = device not reachable or returned an error
     * This is called automatically every 3 seconds by statusChecker.
     */
    private void checkEspStatus() {
        Request req = new Request.Builder().url(ESP_HOST + "/status").build();

        http.newCall(req).enqueue(new Callback() {

            @Override
            public void onFailure(@NonNull Call call, @NonNull IOException e) {
                runOnUiThread(() -> imgStatus.setColorFilter(Color.RED));
            }

            @Override
            public void onResponse(@NonNull Call call, @NonNull Response response) {
                runOnUiThread(() ->
                        imgStatus.setColorFilter(
                                response.isSuccessful() ? Color.GREEN : Color.RED));
            }
        });
    }


    // =========================================================================
    //  SECTION 2 — SAVING & LOADING TEXT (SharedPreferences)
    // =========================================================================

    /**
     * Saves the current values of all editable fields to SharedPreferences.
     * This is called on pause and on successful send, so values survive app restarts.
     * Saved fields: edR2C1, edR2C2, spR2C3, edR3C1, edR3C2, spR3C3,
     *               msg2–msg5 text and checked state.
     */
    private void saveText() {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        sp.edit()
                .putString("r2c1", edR2C1.getText().toString())
                .putString("r2c2", edR2C2.getText().toString())
                .putString("r2c3", spR2C3.getSelectedItem().toString())
                .putString("r3c1", edR3C1.getText().toString())
                .putString("r3c2", edR3C2.getText().toString())
                .putString("r3c3", spR3C3.getSelectedItem().toString())
                .putString("msg1_text", edMsg1.getText().toString())
                .putString("msg2_text", edMsg2.getText().toString())
                .putString("msg3_text", edMsg3.getText().toString())
                .putString("msg4_text", edMsg4.getText().toString())
                .putString("msg5_text", edMsg5.getText().toString())
                .putBoolean("msg1_checked", cbMsg1.isChecked())
                .putBoolean("msg2_checked", cbMsg2.isChecked())
                .putBoolean("msg3_checked", cbMsg3.isChecked())
                .putBoolean("msg4_checked", cbMsg4.isChecked())
                .putBoolean("msg5_checked", cbMsg5.isChecked())
                .apply();
    }

    /**
     * Restores previously saved field values from SharedPreferences into the UI.
     * Called once in onCreate() to repopulate the screen after an app restart.
     */
    private void loadSavedText() {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);

        edR2C1.setText(sp.getString("r2c1", ""));
        edR2C2.setText(sp.getString("r2c2", ""));
        edR3C1.setText(sp.getString("r3c1", ""));
        edR3C2.setText(sp.getString("r3c2", ""));

        edMsg1.setText(sp.getString("msg1_text", ""));
        edMsg2.setText(sp.getString("msg2_text", ""));
        edMsg3.setText(sp.getString("msg3_text", ""));
        edMsg4.setText(sp.getString("msg4_text", ""));
        edMsg5.setText(sp.getString("msg5_text", ""));

        cbMsg1.setChecked(sp.getBoolean("msg1_checked", false));
        cbMsg2.setChecked(sp.getBoolean("msg2_checked", false));
        cbMsg3.setChecked(sp.getBoolean("msg3_checked", false));
        cbMsg4.setChecked(sp.getBoolean("msg4_checked", false));
        cbMsg5.setChecked(sp.getBoolean("msg5_checked", false));

        // Restore spinner selections for the schedule dropdowns
        setSpinnerSelection(spR2C3, sp.getString("r2c3", ""));
        setSpinnerSelection(spR3C3, sp.getString("r3c3", ""));
    }

    /**
     * Selects the item in a spinner that matches the given saved string.
     * Does nothing if the saved value is empty or not found in the options.
     *
     * @param spinner The spinner to update.
     * @param saved   The previously saved value to look for.
     */
    private void setSpinnerSelection(Spinner spinner, String saved) {
        if (saved == null || saved.isEmpty()) return;

        String norm = saved.trim();
        for (int i = 0; i < MainActivity.SCH_OPTIONS.length; i++) {
            if (MainActivity.SCH_OPTIONS[i].trim().equals(norm)) {
                spinner.setSelection(i);
                return;
            }
        }
    }


    // =========================================================================
    //  SECTION 3 — SAVED WI-FI DEVICE MANAGEMENT
    // =========================================================================

    /**
     * Sets up the spinner that lists saved Wi-Fi devices.
     * When the user picks a device from the dropdown:
     *   - If already connected to that network → shows "Already connected" toast
     *   - Otherwise → attempts to connect using the saved password
     * The first item-selected event (on first load) is suppressed to avoid
     * triggering an unwanted connection when the spinner first populates.
     */
    private void initializeSavedWifiSpinner() {
        savedDeviceAdapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, savedDeviceNames);
        savedDeviceAdapter.setDropDownViewResource(
                android.R.layout.simple_spinner_dropdown_item);
        spSavedDevices.setAdapter(savedDeviceAdapter);

        spSavedDevices.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {

            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {

                // Ignore the automatic selection on first load or while we're
                // programmatically populating the spinner
                if (isFirstSpinnerLoad || suppressSpinnerSelection) {
                    isFirstSpinnerLoad = false;
                    return;
                }

                if (position < 0 || position >= savedDeviceNames.size()) return;

                String selectedSsid = savedDeviceNames.get(position);

                // Already on this network? No need to reconnect
                if (normalizeSsid(selectedSsid).equals(normalizeSsid(currentConnectedSsid))) {
                    Toast.makeText(MainActivity.this,
                            "Already connected to " + selectedSsid, Toast.LENGTH_SHORT).show();
                    return;
                }

                // Look up the saved password and initiate connection
                String password = savedDevicePasswords.getOrDefault(selectedSsid, "");
                connectToSavedWifi(selectedSsid, password);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) { /* nothing to do */ }
        });
    }

    /**
     * Loads all saved Wi-Fi devices from SharedPreferences and populates
     * the savedDeviceNames list and savedDevicePasswords map.
     * The data is stored as a JSON array:
     *   [ {"ssid": "MyNetwork", "password": "secret"}, ... ]
     * Duplicate SSIDs are merged — the last entry wins.
     */
    private void loadSavedWifiDevices() {
        suppressSpinnerSelection = true; // prevent spinner events while we fill the list
        savedDeviceNames.clear();
        savedDevicePasswords.clear();

        try {
            SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
            String json = sp.getString(WIFI_PREF_KEY, "[]");
            JSONArray array = new JSONArray(json);

            // Use a LinkedHashMap to deduplicate by SSID while preserving order
            LinkedHashMap<String, String> mergedBySsid = new LinkedHashMap<>();
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.getJSONObject(i);
                String ssid = normalizeSsid(obj.getString("ssid"));
                if (!ssid.isEmpty()) {
                    mergedBySsid.put(ssid, obj.optString("password", ""));
                }
            }

            for (Map.Entry<String, String> e : mergedBySsid.entrySet()) {
                savedDeviceNames.add(e.getKey());
                savedDevicePasswords.put(e.getKey(), e.getValue());
            }

            savedDeviceAdapter.notifyDataSetChanged();

        } catch (Exception e) {
            Log.e(TAG, "Failed to load saved Wi-Fi devices", e);
        } finally {
            suppressSpinnerSelection = false;
        }
    }

    /**
     * Saves a Wi-Fi device (SSID + password) to SharedPreferences.
     * If the SSID already exists in the saved list, its entry is updated in-place.
     * Reloads the saved device list afterward to refresh the spinner.
     *
     * @param ssid     The network name (SSID) to save.
     * @param password The Wi-Fi password for that network.
     */
    private void saveWifiDevice(String ssid, String password) {
        try {
            String norm = normalizeSsid(ssid);
            if (norm.isEmpty()) return;

            SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
            JSONArray array = new JSONArray(sp.getString(WIFI_PREF_KEY, "[]"));

            boolean exists = false;
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.getJSONObject(i);
                if (normalizeSsid(obj.getString("ssid")).equals(norm)) {
                    obj.put("ssid",     norm);
                    obj.put("password", password);
                    exists = true;
                    break;
                }
            }

            if (!exists) {
                JSONObject newObj = new JSONObject();
                newObj.put("ssid",     norm);
                newObj.put("password", password);
                array.put(newObj);
            }

            sp.edit().putString(WIFI_PREF_KEY, array.toString()).apply();
            loadSavedWifiDevices(); // refresh the spinner

        } catch (Exception e) {
            Log.e(TAG, "Failed to save Wi-Fi device", e);
        }
    }

    /**
     * Removes a saved Wi-Fi device from SharedPreferences by its SSID.
     * Reloads the saved device list afterward.
     *
     * @param ssid The network name to remove.
     */
    private void removeWifiDevice(String ssid) {
        try {
            String norm = normalizeSsid(ssid);
            SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
            JSONArray oldArray = new JSONArray(sp.getString(WIFI_PREF_KEY, "[]"));
            JSONArray newArray = new JSONArray();

            for (int i = 0; i < oldArray.length(); i++) {
                JSONObject obj = oldArray.getJSONObject(i);
                if (!normalizeSsid(obj.getString("ssid")).equals(norm)) {
                    newArray.put(obj); // keep everything that is NOT the removed SSID
                }
            }

            sp.edit().putString(WIFI_PREF_KEY, newArray.toString()).apply();
            loadSavedWifiDevices();

        } catch (Exception e) {
            Log.e(TAG, "Failed to remove Wi-Fi device", e);
        }
    }

    /**
     * Renames or updates the password for a saved Wi-Fi device.
     * Internally: removes the old entry, then saves a new one.
     *
     * @param oldSsid     The SSID to replace.
     * @param newSsid     The new SSID name (can be the same if only password is changing).
     * @param newPassword The new password.
     */
    private void updateWifiDevice(String oldSsid, String newSsid, String newPassword) {
        removeWifiDevice(oldSsid);
        saveWifiDevice(newSsid, newPassword);
    }

    /**
     * Returns true if the given SSID is already in our saved device list.
     *
     * @param ssid The network name to check.
     */
    private boolean isWifiAlreadySaved(String ssid) {
        String n = normalizeSsid(ssid);
        return !n.isEmpty() && savedDeviceNames.contains(n);
    }


    // =========================================================================
    //  SECTION 4 — WI-FI CONNECTION LOGIC
    // =========================================================================

    /**
     * Opens a dialog that lets the user:
     *   1. Scan for nearby Wi-Fi networks (shown in a spinner)
     *   2. Optionally type an SSID manually
     *   3. Enter the password
     *   4. Save the device and connect to it
     * A "Refresh" button triggers a fresh Wi-Fi scan.
     * The dialog also autopopulates the current connected network.
     */
    @SuppressLint("SetTextI18n")
    private void showConnectAndSaveDialog() {
        View dialogView = LayoutInflater.from(this)
                .inflate(R.layout.dialog_connect_save_wifi, null);

        Button    btnRefreshScan  = dialogView.findViewById(R.id.btnRefreshScan);
        Spinner   spinnerSsids    = dialogView.findViewById(R.id.spinnerSsids);
        EditText  editManualSsid  = dialogView.findViewById(R.id.editManualSsid);
        EditText  editPassword    = dialogView.findViewById(R.id.editPassword);
        TextView  txtScanStatus   = dialogView.findViewById(R.id.txtScanStatus);

        ArrayList<String> scanSsids = new ArrayList<>();
        ArrayAdapter<String> scanAdapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, scanSsids);
        scanAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerSsids.setAdapter(scanAdapter);

        WifiManager wm = (WifiManager)
                getApplicationContext().getSystemService(Context.WIFI_SERVICE);

        final String[] userSelectedSsid        = {""};
        final boolean[] scanCallbackRegistered = {false};
        final boolean[] awaitingScanRefresh    = {false};

        // Runnable to refresh the SSID list from the most recent scan results
        @SuppressLint("SetTextI18n") Runnable refreshScanListUi = () -> {

            if (!hasWifiPermissions()) {
                txtScanStatus.setText(R.string.grant_location_nearby_wi_fi_permission_to_scan);
                return;
            }

            // Location must be ON for scan results to be populated on Android 10-12
            if (isLocationDisabled()) {
                txtScanStatus.setText(
                        "Location services are OFF.\n"
                        + "Enable location to scan Wi-Fi, or enter SSID manually.");
                // Still try to show previously cached results
            }

            scanSsids.clear();
            scanSsids.addAll(buildDedupedScanSsids(wm));

            // Also add the currently connected network if it is not already listed
            String current = normalizeSsid(getCurrentConnectedSsid());
            if (!current.isEmpty() && !scanSsids.contains(current)) {
                scanSsids.add(0, current);
            }

            txtScanStatus.setText(scanSsids.isEmpty()
                    ? "No networks in last scan. Tap Refresh or enter SSID manually."
                    : scanSsids.size() + " network(s). Tap Refresh to update.");

            scanAdapter.notifyDataSetChanged();

            // Try to restore the user's previous selection, else select current network
            String preserve = userSelectedSsid[0];
            if (!preserve.isEmpty()) {
                int sel = scanSsids.indexOf(preserve);
                if (sel >= 0) { spinnerSsids.setSelection(sel); return; }
            }
            if (!current.isEmpty()) {
                int sel = scanSsids.indexOf(current);
                if (sel >= 0) {
                    spinnerSsids.setSelection(sel);
                    userSelectedSsid[0] = current;
                }
            }
        };

        // Callback that fires when the system finishes a Wi-Fi scan
        WifiManager.ScanResultsCallback scanCallback = new WifiManager.ScanResultsCallback() {
            @Override
            public void onScanResultsAvailable() {
                if (!awaitingScanRefresh[0]) return;
                awaitingScanRefresh[0] = false;
                runOnUiThread(refreshScanListUi);
            }
        };

        // Remember what the user picks from the spinner
        spinnerSsids.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position >= 0 && position < scanSsids.size()) {
                    userSelectedSsid[0] = scanSsids.get(position);
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });

        // Refresh button: request a new Wi-Fi scan
        btnRefreshScan.setOnClickListener(v -> {
            if (!hasWifiPermissions()) {
                txtScanStatus.setText("Permission required for Wi‑Fi scan.");
                requestPermissions();
                return;
            }

            // Check if location services are enabled before attempting a scan
            if (isLocationDisabled()) {
                promptToEnableLocation(txtScanStatus);
                return;
            }

            awaitingScanRefresh[0] = true;
            if (!scanCallbackRegistered[0]) {
                wm.registerScanResultsCallback(getMainExecutor(), scanCallback);
                scanCallbackRegistered[0] = true;
            }
            refreshScanListUi.run();
            triggerWifiScan(wm, txtScanStatus);
        });

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Connect & save device")
                .setView(dialogView)
                .setPositiveButton("Save & connect", null)
                .setNegativeButton("Cancel", null)
                .create();

        dialog.setOnShowListener(d -> {

            // Override positive button to validate before dismissing
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {

                // Manual SSID takes priority over spinner selection
                String manual      = normalizeSsid(editManualSsid.getText().toString());
                String fromSpinner = "";
                int pos = spinnerSsids.getSelectedItemPosition();
                if (pos >= 0 && pos < scanSsids.size()) {
                    fromSpinner = scanSsids.get(pos);
                }

                String ssid     = !manual.isEmpty() ? manual : normalizeSsid(fromSpinner);
                String password = editPassword.getText().toString().trim();

                if (ssid.isEmpty()) {
                    Toast.makeText(MainActivity.this,
                            "Select or enter an SSID", Toast.LENGTH_SHORT).show();
                    return;
                }
                // Wi-Fi must be ON before we can connect
                if (!isWifiEnabled()) {
                    promptToEnableWifi();
                    return;
                }

                saveWifiDevice(ssid, password);
                connectToSavedWifi(ssid, password);
                dialog.dismiss();
            });

            // Populate the list right away if we have permission
            if (hasWifiPermissions()) {
                // Also check if location services are enabled
                if (isLocationDisabled()) {
                    txtScanStatus.setText(
                            "Location services are OFF.\n"
                            + "Tap Refresh to enable location, or enter SSID manually.");
                    // Still populate with whatever cached results are available
                    refreshScanListUi.run();
                    // Auto-prompt the user to enable location
                    promptToEnableLocation(txtScanStatus);
                } else {
                    txtScanStatus.setText("Tap Refresh to update list.");
                    refreshScanListUi.run();
                }
            } else {
                txtScanStatus.setText("Permission required for Wi‑Fi scan.");
                requestPermissions();
            }
        });

        // Clean up the scan callback when the dialog closes
        dialog.setOnDismissListener(d -> {
            if (scanCallbackRegistered[0]) {
                try { wm.unregisterScanResultsCallback(scanCallback); }
                catch (Throwable ignored) { }
                scanCallbackRegistered[0] = false;
            }
            awaitingScanRefresh[0] = false;
        });

        dialog.show();
    }

    /**
     * Initiates an Android Wi-Fi connection request using WifiNetworkSpecifier.
     * HOW IT WORKS:
     *   - Android API 29+ requires using NetworkRequest with WifiNetworkSpecifier
     *     to connect to a specific SSID programmatically.
     *   - The network callback (activeWifiCallback) MUST stay registered for the
     *     connection to remain active — unregistering it drops the network.
     *   - A timeout of WIFI_CONNECT_TIMEOUT_MS (30 s) is enforced.
     *   - The process is bound to the chosen network so HTTP requests go over Wi-Fi.
     * @param ssid     The SSID to connect to.
     * @param password The WPA2 password (empty string for open networks).
     */
    private void connectToSavedWifi(String ssid, String password) {

        if (isWifiConnecting) {
            Toast.makeText(this, "A Wi-Fi connection is already in progress", Toast.LENGTH_SHORT).show();
            return;
        }

        cancelActiveWifiConnect(); // tear down any previous connection attempt

        if (!hasWifiPermissions()) {
            Toast.makeText(this, "Wi-Fi permission not granted", Toast.LENGTH_LONG).show();
            requestPermissions();
            return;
        }

        isWifiConnecting = true;

        try {
            // Build the specifier that describes the target network
            WifiNetworkSpecifier.Builder specifierBuilder =
                    new WifiNetworkSpecifier.Builder().setSsid(ssid);
            if (password != null && !password.isEmpty()) {
                specifierBuilder.setWpa2Passphrase(password);
            }

            NetworkRequest networkRequest = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .setNetworkSpecifier(specifierBuilder.build())
                    .build();

            ConnectivityManager cm =
                    (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);

            // 'connected[0]' prevents race conditions between onAvailable,
            // onUnavailable, and the timeout firing at the same time.
            final boolean[] connected = {false};

            ConnectivityManager.NetworkCallback networkCallback =
                    new ConnectivityManager.NetworkCallback() {

                        @Override
                        public void onAvailable(@NonNull Network network) {
                            super.onAvailable(network);
                            synchronized (connected) {
                                if (connected[0]) return; // already handled
                                connected[0] = true;
                            }
                            cm.bindProcessToNetwork(network); // route all HTTP through this Wi-Fi
                            finishWifiConnect(true, ssid, null, cm, this);
                        }

                        @Override
                        public void onUnavailable() {
                            super.onUnavailable();
                            synchronized (connected) {
                                if (connected[0]) return; // success already fired
                            }
                            finishWifiConnect(false, ssid,
                                    "Unable to connect to " + ssid, cm, this);
                        }

                        @Override
                        public void onLost(@NonNull Network network) {
                            super.onLost(network);
                            boolean wasConnected;
                            synchronized (connected) {
                                wasConnected  = connected[0];
                                connected[0] = false;
                            }
                            if (!wasConnected) return; // lost before we ever connected — ignore
                            handleWifiConnectionLost(ssid, cm, this);
                        }
                    };

            activeWifiCallback = networkCallback;

            // Schedule a timeout in case neither onAvailable nor onUnavailable fires
            wifiConnectTimeoutRunnable = () -> {
                synchronized (connected) {
                    if (connected[0]) return; // success beat the timeout
                }
                finishWifiConnect(false, ssid,
                        "Connection to " + ssid + " timed out", cm, networkCallback);
            };

            handler.postDelayed(wifiConnectTimeoutRunnable, WIFI_CONNECT_TIMEOUT_MS);

            cm.requestNetwork(networkRequest, networkCallback, WIFI_CONNECT_TIMEOUT_MS);

        } catch (Exception e) {
            cancelActiveWifiConnect();
            Toast.makeText(this, "Error: " + e.getMessage(), Toast.LENGTH_LONG).show();
            Log.e(TAG, "Failed to connect to Wi-Fi: " + ssid, e);
        }
    }

    /**
     * Called when a Wi-Fi connection attempt either succeeds or fails.
     * On SUCCESS:
     *   - The callback is intentionally NOT unregistered (it keeps the link alive).
     *   - currentConnectedSsid is updated.
     *   - A "Connected to X" toast is shown.
     * On FAILURE:
     *   - The callback is unregistered (it is no longer needed).
     *   - The process network binding is cleared.
     *   - An error toast is shown if a message was provided.
     * @param success        Whether the connection succeeded.
     * @param ssid           The target SSID.
     * @param failureMessage Error message to show on failure (maybe null).
     * @param cm             The ConnectivityManager.
     * @param callback       The NetworkCallback that was used for this attempt.
     */
    private void finishWifiConnect(boolean success, String ssid, String failureMessage,
                                   ConnectivityManager cm,
                                   ConnectivityManager.NetworkCallback callback) {
        runOnUiThread(() -> {
            // Always cancel the timeout on any outcome
            if (wifiConnectTimeoutRunnable != null) {
                handler.removeCallbacks(wifiConnectTimeoutRunnable);
                wifiConnectTimeoutRunnable = null;
            }
            isWifiConnecting = false;

            if (success) {
                // Keep activeWifiCallback registered — the connection depends on it
                currentConnectedSsid = ssid;
                Toast.makeText(MainActivity.this,
                        "Connected to " + ssid, Toast.LENGTH_SHORT).show();
            } else {
                // Clean up callback and network binding on failure
                if (callback != null && callback == activeWifiCallback) {
                    try { cm.unregisterNetworkCallback(callback); }
                    catch (Throwable ignored) { }
                    activeWifiCallback = null;
                }
                try { cm.bindProcessToNetwork(null); }
                catch (Throwable ignored) { }

                if (failureMessage != null) {
                    Toast.makeText(MainActivity.this,
                            failureMessage, Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    /**
     * Called when a previously established Wi-Fi connection is dropped unexpectedly.
     * Cleans up the callback, unbinds the process network, and resets state.
     *
     * @param ssid     The SSID that was lost.
     * @param cm       The ConnectivityManager.
     * @param callback The NetworkCallback that was monitoring the connection.
     */
    private void handleWifiConnectionLost(String ssid,
                                          ConnectivityManager cm,
                                          ConnectivityManager.NetworkCallback callback) {
        runOnUiThread(() -> {
            if (callback != null && callback == activeWifiCallback) {
                try { cm.unregisterNetworkCallback(callback); }
                catch (Throwable ignored) { }
                activeWifiCallback = null;
            }
            try { cm.bindProcessToNetwork(null); }
            catch (Throwable ignored) { }

            currentConnectedSsid = "";
            isWifiConnecting     = false;
            Toast.makeText(MainActivity.this,
                    "Connection to " + ssid + " lost", Toast.LENGTH_SHORT).show();
        });
    }

    /**
     * Cancels any in-progress Wi-Fi connection attempt.
     * - Removes the pending timeout task
     * - Unregisters the network callback (this also tears down a WifiNetworkSpecifier link)
     * - Unbinds the process from the network
     */
    private void cancelActiveWifiConnect() {
        if (wifiConnectTimeoutRunnable != null) {
            handler.removeCallbacks(wifiConnectTimeoutRunnable);
            wifiConnectTimeoutRunnable = null;
        }
        if (activeWifiCallback != null) {
            try {
                ConnectivityManager cm =
                        (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
                cm.unregisterNetworkCallback(activeWifiCallback);
            } catch (Throwable ignored) { }
            activeWifiCallback = null;
        }
        try {
            ConnectivityManager cm =
                    (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            cm.bindProcessToNetwork(null);
        } catch (Throwable ignored) { }

        isWifiConnecting = false;
    }


    // =========================================================================
    //  SECTION 5 — WI-FI SCANNING HELPERS
    // =========================================================================

    /**
     * Asks Android to start a new Wi-Fi scan.
     * Results arrive via the WifiManager.ScanResultsCallback registered in the dialog.
     * Note: Android throttles scan frequency to protect battery life,
     * so repeated rapid scans may be blocked by the system.
     * @param wm            The WifiManager.
     * @param txtScanStatus A TextView to show status messages to the user.
     */
    @SuppressLint({"MissingPermission", "deprecation", "SetTextI18n"})
    private void triggerWifiScan(WifiManager wm, TextView txtScanStatus) {
        if (!hasWifiPermissions()) {
            Toast.makeText(this,
                    "Location / Nearby Wi‑Fi permission required to scan",
                    Toast.LENGTH_LONG).show();
            requestPermissions();
            return;
        }

        // Location services must be ON for Wi-Fi scanning to work on Android 10-12,
        // and on some Android 13+ OEM implementations. Check before attempting the scan.
        if (isLocationDisabled()) {
            txtScanStatus.setText(
                    "Location services are OFF. Wi-Fi scan will not work.\n"
                    + "Enable location in device settings or enter SSID manually.");
            promptToEnableLocation(txtScanStatus);
            return;
        }

        txtScanStatus.setText("Scanning…");

        boolean started = wm.startScan();
        if (!started) {
            txtScanStatus.setText(
                    "Scan limited by the system. Retry shortly or enter SSID manually.");
            Toast.makeText(this,
                    "Scan throttled — try again in a moment", Toast.LENGTH_SHORT).show();
        }
    }

    /**
     * Reads the latest Wi-Fi scan results and returns a deduplicated, sorted list of SSIDs.
     * If a network appears multiple times (e.g. multiple access points with the same name),
     * only the entry with the strongest signal is kept.
     * @param wm The WifiManager to read scan results from.
     * @return Sorted list of unique SSID strings.
     */
    @SuppressLint("MissingPermission")
    private List<String> buildDedupedScanSsids(WifiManager wm) {
        ArrayList<String> out = new ArrayList<>();

        try {
            // Build a map: SSID → best (highest) signal level seen
            Map<String, Integer> bestLevelBySsid = new LinkedHashMap<>();

            for (ScanResult r : wm.getScanResults()) {
                if (r.SSID == null || r.SSID.isEmpty()) continue;

                String norm = normalizeSsid(r.SSID);
                if (norm.isEmpty()) continue;

                Integer prev = bestLevelBySsid.get(norm);
                if (prev == null || r.level > prev) {
                    bestLevelBySsid.put(norm, r.level);
                }
            }

            out.addAll(bestLevelBySsid.keySet());
            out.sort(String.CASE_INSENSITIVE_ORDER); // alphabetical

        } catch (Exception e) {
            Log.e(TAG, "Failed to read Wi-Fi scan results", e);
        }

        return out;
    }

    /**
     * Returns the SSID of the Wi-Fi network the phone is currently connected to.
     * Returns an empty string if not connected or if the SSID cannot be determined.
     */
    @SuppressLint("MissingPermission")
    private String getCurrentConnectedSsid() {
        try {
            WifiManager wifiManager =
                    (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            WifiInfo wifiInfo = wifiManager.getConnectionInfo();

            if (wifiInfo == null) return "";

            String ssid = wifiInfo.getSSID();
            if (ssid == null) return "";

            // Android wraps SSIDs in quotes; "<unknown ssid>" means not connected
            if (ssid.equalsIgnoreCase("<unknown ssid>")
                    || "\"<unknown ssid>\"".equalsIgnoreCase(ssid)) return "";

            return normalizeSsid(ssid.replace("\"", ""));

        } catch (Exception e) {
            return "";
        }
    }


    // =========================================================================
    //  SECTION 6 — ESP32 WI-FI CREDENTIALS DIALOG
    // =========================================================================

    /**
     * Shows a dialog to update the Wi-Fi credentials stored on the ESP32 itself.
     * This is different from saving a device in the app — it sends the new
     * SSID/password directly to the ESP32 so the ESP32 can connect to a different
     * router after it reboots.
     * The user must enter a new SSID and password. A confirmation popup appears
     * before the credentials are actually sent to the device.
     */
    private void showSettingsDialog() {
        EditText newSsidInput = new EditText(this);
        newSsidInput.setHint("Enter New SSID");

        EditText newPasswordInput = new EditText(this);
        newPasswordInput.setHint("Enter New Password");
        newPasswordInput.setInputType(
                android.text.InputType.TYPE_CLASS_TEXT
                        | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(50, 40, 50, 10);
        layout.addView(newSsidInput);
        layout.addView(newPasswordInput);

        new AlertDialog.Builder(this)
                .setTitle("New Wi-Fi Credentials")
                .setView(layout)
                .setMessage("Please enter new SSID and Password.")
                .setPositiveButton("OK", (dialog, which) -> {
                    String newSsid     = normalizeSsid(newSsidInput.getText().toString());
                    String newPassword = newPasswordInput.getText().toString().trim();

                    if (!newSsid.isEmpty() && !newPassword.isEmpty()) {
                        showConfirmPopup(newSsid, newPassword); // ask user to confirm
                    } else {
                        Toast.makeText(this,
                                "Please enter both SSID and Password",
                                Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    /**
     * Shows a confirmation popup before sending new Wi-Fi credentials to the ESP32.
     * Displays the SSID and password so the user can double-check before confirming.
     *
     * @param ssid     The new SSID to send.
     * @param password The new password to send.
     */
    private void showConfirmPopup(String ssid, String password) {
        String message = "Do you want to update this Wi-Fi?\n\n"
                + "SSID: " + ssid + "\n"
                + "Password: " + password;

        new AlertDialog.Builder(this)
                .setTitle("Confirm")
                .setMessage(message)
                .setPositiveButton("Confirm",
                        (dialog, which) -> confirmWifiCredentials(ssid, password))
                .setNegativeButton("Cancel", null)
                .show();
    }

    /**
     * Sends new Wi-Fi credentials to the ESP32 via HTTP GET.
     * On success, the device's saved credentials are also updated in the app.
     * The user is then prompted to reconnect from their phone's Wi-Fi settings.
     * @param ssid     New SSID for the ESP32 to remember.
     * @param password New password for the ESP32 to remember.
     */
    private void confirmWifiCredentials(String ssid, String password) {
        String oldSsid    = currentConnectedSsid;
        String configUrl  = ESP_HOST + "/setwifi?ssid=" + ssid + "&pass=" + password;

        Request configRequest = new Request.Builder().url(configUrl).build();

        http.newCall(configRequest).enqueue(new Callback() {

            @Override
            public void onFailure(@NonNull Call call, @NonNull IOException e) {
                runOnUiThread(() ->
                        Toast.makeText(MainActivity.this,
                                "Failed: " + e.getMessage(), Toast.LENGTH_SHORT).show());
            }

            @Override
            public void onResponse(@NonNull Call call, @NonNull Response response) {
                runOnUiThread(() -> {
                    if (response.isSuccessful()) {
                        updateWifiDevice(oldSsid, ssid, password);

                        new AlertDialog.Builder(MainActivity.this)
                                .setTitle("Success")
                                .setMessage("Wi‑Fi updated successfully.\n\n"
                                        + "Now reconnect once from Wi‑Fi settings.")
                                .setPositiveButton("OK", null)
                                .show();
                    } else {
                        Toast.makeText(MainActivity.this,
                                "Error: " + response.code(), Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
    }


    // =========================================================================
    //  SECTION 7 — PERMISSIONS
    // =========================================================================

    /**
     * Requests the permissions needed to scan and connect to Wi-Fi networks.
     * On Android 13+ (TIRAMISU): requires NEARBY_WIFI_DEVICES.
     * On older Android:           requires ACCESS_COARSE_LOCATION or ACCESS_FINE_LOCATION.
     * These permissions are needed because Wi-Fi scanning can reveal the user's location.
     * The system shows a permission popup to the user.
     */
    private void requestPermissions() {
        ArrayList<String> permissions = new ArrayList<>();
        permissions.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        permissions.add(Manifest.permission.ACCESS_FINE_LOCATION);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.NEARBY_WIFI_DEVICES);
        }

        ActivityCompat.requestPermissions(
                this, permissions.toArray(new String[0]), 1001);
    }

    /**
     * Checks whether the app currently holds the permissions required for Wi-Fi operations.
     *
     * @return true if the necessary permission is granted; false otherwise.
     */
    private boolean hasWifiPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ActivityCompat.checkSelfPermission(
                    this, Manifest.permission.NEARBY_WIFI_DEVICES)
                    == PackageManager.PERMISSION_GRANTED;
        } else {
            return ActivityCompat.checkSelfPermission(
                    this, Manifest.permission.ACCESS_COARSE_LOCATION)
                    == PackageManager.PERMISSION_GRANTED
                    || ActivityCompat.checkSelfPermission(
                    this, Manifest.permission.ACCESS_FINE_LOCATION)
                    == PackageManager.PERMISSION_GRANTED;
        }
    }

    /*
     * Checks whether the device's location services (GPS or Network provider) are enabled.
     * Wi-Fi scanning on Android 10-12 REQUIRES location services to be turned on at the
     * system level, even if the app has the location permission. On Android 13+ with the
     * NEARBY_WIFI_DEVICES permission and neverForLocation flag, location is optional for
     * scanning, but some OEMs still require it. This method provides a reliable check.
     * @return true if at least one location provider (GPS or Network) is enabled.
     */
    /** Returns true if location services are OFF (no GPS or network provider enabled). */
    private boolean isLocationDisabled() {
        try {
            LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) return false;
            return lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
                    || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Checks whether the device's Wi-Fi radio is turned on.
     * WifiNetworkSpecifier requests will fail if Wi-Fi is disabled.
     * This check should be performed before attempting any Wi-Fi connection.
     * @return true if Wi-Fi is enabled; false otherwise.
     */
    @SuppressLint("MissingPermission")
    private boolean isWifiEnabled() {
        try {
            WifiManager wm = (WifiManager)
                    getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            return wm != null && wm.isWifiEnabled();
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Shows a dialog prompting the user to turn on Wi-Fi.
     * Wi-Fi must be enabled before the app can connect to an ESP32 device.
     * This dialog explains the issue and offers to open the system Wi-Fi Settings.
     */
    private void promptToEnableWifi() {
        new AlertDialog.Builder(this)
                .setTitle("Wi-Fi is Off")
                .setMessage("Wi-Fi must be turned on to connect to a device.\n\n"
                        + "Please enable Wi-Fi in your device settings, then try again.")
                .setPositiveButton("Open Wi-Fi Settings", (dialog, which) -> startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS)))
                .setNegativeButton("Cancel", null)
                .show();
    }

    /**
     * Shows a dialog prompting the user to enable location services.
     * Wi-Fi scanning silently fails when location is off (even with permissions granted).
     * This dialog explains the issue and offers to open the system Location Settings.
     * @param txtScanStatus A TextView (inside the dialog) to show a status message
     *                      when the user declines to enable location.
     */
    @SuppressLint("SetTextI18n")
    private void promptToEnableLocation(TextView txtScanStatus) {
        new AlertDialog.Builder(this)
                .setTitle("Location Required")
                .setMessage("Wi-Fi scanning requires location services to be enabled.\n\n"
                        + "Please turn on Location in your device settings, then come back and tap Refresh.")
                .setPositiveButton("Open Settings", (dialog, which) -> {
                    // Open the system Location Settings page
                    startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
                })
                .setNegativeButton("Not Now", (dialog, which) -> {
                    if (txtScanStatus != null) {
                        txtScanStatus.setText(
                                "Location is OFF. Wi-Fi scan may not work.\n"
                                + "Enter SSID manually or enable location in device settings.");
                    }
                })
                .show();
    }


    // =========================================================================
    //  SECTION 8 — UTILITY / HELPER METHODS
    // =========================================================================

    /**
     * Sends an HTTP POST request with a plain-text body to the ESP32's /update endpoint.
     * Results are delivered to the provided callback on a background thread.
     *
     * @param bodyStr The URL-encoded key=value body string.
     * @param cb      Callback to receive success or failure.
     */
    private void post(String bodyStr, Callback cb) {
        RequestBody body = RequestBody.create(
                bodyStr, MediaType.parse("text/plain; charset=utf-8"));
        Request req = new Request.Builder()
                .url(ESP_HOST + "/update")
                .post(body)
                .build();
        http.newCall(req).enqueue(cb);
    }

    /**
     * Appends a URL-encoded key=value parameter to a StringBuilder.
     * Adds an "&" separator if the builder already has content.
     * Example output: "line1=Platform%2001&line2=Loco%2042"
     * @param data  The StringBuilder to append to.
     * @param key   The parameter name.
     * @param value The parameter value (will be URL-encoded).
     */
    private void appendParam(StringBuilder data, String key, String value) {
        if (data.length() > 0) data.append("&");
        data.append(key).append("=").append(urlEncode(value == null ? "" : value));
    }

    /**
     * Performs minimal URL encoding on a string.
     * Replaces the most common characters that break URL query strings.
     * Characters encoded: space → %20, & → %26, = → %3D, + → %2B
     * @param s The string to encode.
     * @return The URL-safe version of the string.
     */
    private String urlEncode(String s) {
        return s.replace(" ", "%20")
                .replace("&", "%26")
                .replace("=", "%3D")
                .replace("+", "%2B");
    }

    /**
     * Normalizes an SSID string so that comparisons are consistent.
     * Steps performed:
     *   1. Trim leading/trailing whitespace.
     *   2. Strip any wrapping double-quote characters (Android sometimes returns
     *      SSIDs wrapped in quotes, e.g. "\"MyNetwork\"").
     *
     * @param ssid The raw SSID string (maybe null).
     * @return A clean, trimmed SSID string; empty string if input is null or blank.
     */
    private static String normalizeSsid(String ssid) {
        if (ssid == null) return "";

        String s = ssid.trim();
        while (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
            s = s.substring(1, s.length() - 1).trim();
        }
        return s;
    }
}