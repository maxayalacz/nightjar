package com.limelight.preferences;

import com.limelight.ui.NightjarActivity;
import androidx.core.view.ViewCompat;
import com.google.android.material.button.MaterialButton;
import androidx.appcompat.app.AlertDialog;
import com.limelight.ui.NavigationDialogBuilder;
import android.content.res.TypedArray;
import android.os.Bundle;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.limelight.R;
import com.limelight.binding.input.ControllerButtonMap;
import com.limelight.binding.input.ControllerAxisMap;
import com.limelight.ui.TopAppBar;
import com.limelight.ui.ControllerStudioCardView;
import com.limelight.utils.UiHelper;

import java.util.Map;

/** Lets the user choose what each physical controller button sends to the host. */
public class ControllerMappingActivity extends NightjarActivity {
    /** A TV lays out Settings' screens at {@link com.limelight.ui.AppTheme#TV_COMPACT_PERCENT} of the interface size. */
    @Override
    protected boolean compactOnTelevision() {
        return true;
    }

    private TextView deviceView;
    private LinearLayout mappingList;
    private Button resetButton;
    private String deviceKey;
    private String deviceName;
    private ControllerButtonMap map;
    private ControllerAxisMap axisMap;
    private MaterialButton axisButton;
    private ControllerStudioCardView studio;
    static final String EXTRA_KEY = "controller.key";
    static final String EXTRA_NAME = "controller.name";
    private boolean capturing;
    private int previewId = Integer.MIN_VALUE;
    private final androidx.activity.OnBackPressedCallback captureBack =
            new androidx.activity.OnBackPressedCallback(false) {
                @Override
                public void handleOnBackPressed() {
                    setCapturing(false);
                    refresh();
                }
            };

    private void setCapturing(boolean active) {
        capturing = active;
        captureBack.setEnabled(active);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getOnBackPressedDispatcher().addCallback(this, captureBack);
        UiHelper.setLocale(this);
        android.widget.FrameLayout page = TopAppBar.setUpPage(this, R.string.controller_mapping_title, this::finish);

        float density = getResources().getDisplayMetrics().density;
        int padding = Math.round(16 * density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        TextView intro = new TextView(this);
        intro.setText(R.string.controller_mapping_intro);
        intro.setTextAppearance(this, R.style.TextAppearance_Nightjar_Body);
        root.addView(intro);

        deviceView = new TextView(this);
        ViewCompat.setAccessibilityLiveRegion(deviceView, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE);
        deviceView.setTextAppearance(this, R.style.TextAppearance_Nightjar_Label);
        deviceView.setTextColor(accentColor());
        deviceView.setPadding(0, padding * 3 / 2, 0, padding / 2);
        root.addView(deviceView);

        studio = new ControllerStudioCardView(this);
        root.addView(studio);

        MaterialButton capture = new MaterialButton(this);
        capture.setId(R.id.controller_mapping_capture);
        capture.setText(R.string.controller_mapping_capture);
        capture.setOnClickListener(v -> {
            setCapturing(true);
            deviceView.setText(R.string.controller_mapping_press);
        });
        root.addView(capture);

        axisButton = new MaterialButton(this, null, R.attr.nightjarButtonTonalStyle);
        axisButton.setText(R.string.controller_axes_title);
        axisButton.setOnClickListener(v -> chooseAxis());
        root.addView(axisButton);

        MaterialButton testButton = new MaterialButton(this, null, R.attr.nightjarButtonTonalStyle);
        testButton.setText(R.string.controller_test_open);
        testButton.setOnClickListener(v -> startActivity(new android.content.Intent(this, ControllerTestActivity.class)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)));
        root.addView(testButton);

        MaterialButton calibrateButton = new MaterialButton(this, null, R.attr.nightjarButtonTonalStyle);
        calibrateButton.setText(R.string.stick_calibration_title);
        calibrateButton.setOnClickListener(v -> startActivity(new android.content.Intent(this, StickCalibrationActivity.class)));
        root.addView(calibrateButton);

        mappingList = new LinearLayout(this);
        mappingList.setOrientation(LinearLayout.VERTICAL);
        root.addView(mappingList);

        resetButton = new MaterialButton(this, null, R.attr.nightjarButtonDestructiveStyle);
        resetButton.setText(R.string.controller_mapping_reset);
        resetButton.setOnClickListener(v -> {
            map = new ControllerButtonMap();
            map.save(this, deviceKey);
            axisMap = new ControllerAxisMap();
            axisMap.save(this, deviceKey);
            refresh();
        });
        root.addView(resetButton);

        TopAppBar.addScrollingBody(page, root);
        if (!com.limelight.ui.PortalBackgroundHelper.isRobolectric()) {
            root.setPadding(padding, padding, padding, padding);
            com.limelight.ui.OneUiThemeApplier.applyFrostedCard(
                    root,
                    com.limelight.ui.PortalBackgroundHelper.getShaderView(this),
                    com.limelight.ui.FlowingAuroraView.CornerMode.ALL,
                    22f);
        }
        UiHelper.notifyNewRootView(this);

        if (!selectFromTester(getIntent())) selectSingleConnectedController();
    }

    @Override protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        setCapturing(false);
        if (selectFromTester(intent)) refresh();
    }

    private boolean selectFromTester(android.content.Intent intent) {
        String key = intent.getStringExtra(EXTRA_KEY);
        if (key == null) return false;
        previewId = Integer.MIN_VALUE;
        deviceKey = key;
        deviceName = intent.getStringExtra(EXTRA_NAME);
        reloadMaps();
        return true;
    }

    @Override protected void onResume() {
        super.onResume();
        if (deviceKey != null) reloadMaps();
        studio.syncFromPreferences(android.preference.PreferenceManager.getDefaultSharedPreferences(this));
        refresh();
    }

    @Override protected void onPause() {
        setCapturing(false);
        previewId = Integer.MIN_VALUE;
        studio.clearInput();
        super.onPause();
    }

    private void editControl(int key) {
        if (capturing) {
            setCapturing(false);
            refresh();
        }
        if (key == KeyEvent.KEYCODE_BUTTON_L2) chooseAxisSource(ControllerAxisMap.LT);
        else if (key == KeyEvent.KEYCODE_BUTTON_R2) chooseAxisSource(ControllerAxisMap.RT);
        else if (key == KeyEvent.KEYCODE_DPAD_UP) chooseDpadTarget(0);
        else if (key == KeyEvent.KEYCODE_DPAD_DOWN) chooseDpadTarget(1);
        else if (key == KeyEvent.KEYCODE_DPAD_LEFT) chooseDpadTarget(2);
        else if (key == KeyEvent.KEYCODE_DPAD_RIGHT) chooseDpadTarget(3);
        else if (ControllerButtonMap.isRemappableSource(key)) chooseTarget(key);
    }

    protected void selectSingleConnectedController() {
        InputDevice found = null;
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice device = InputDevice.getDevice(id);
            if (device == null || device.isVirtual() ||
                    (device.getSources() & InputDevice.SOURCE_GAMEPAD) != InputDevice.SOURCE_GAMEPAD) {
                continue;
            }
            if (found != null) {
                return; // Several controllers: wait for a button press to pick one
            }
            found = device;
        }
        if (found != null) {
            select(found.getVendorId(), found.getProductId(), found.getName());
        }
    }

    protected void select(int vendorId, int productId, String name) {
        previewId = Integer.MIN_VALUE;
        deviceName = name == null || name.trim().isEmpty() ? getString(R.string.controller_mapping_unnamed) : name.trim();
        deviceKey = ControllerButtonMap.deviceKey(vendorId, productId, name);
        reloadMaps();
    }

    private void reloadMaps() {
        map = ControllerButtonMap.load(this, deviceKey);
        axisMap = ControllerAxisMap.load(this, deviceKey);
    }

    private void refresh() {
        studio.showMappings(deviceKey);
        studio.setEditor(deviceKey == null ? null : this::editControl);
        rebuild();
        com.limelight.ui.SubPageFocus.apply(this, findViewById(R.id.page_content));
    }

    private void rebuild() {
        mappingList.removeAllViews();
        axisButton.setEnabled(deviceKey != null);
        if (deviceKey == null) {
            deviceView.setText(R.string.controller_mapping_waiting);
            resetButton.setVisibility(View.GONE);
            return;
        }
        deviceView.setText(deviceName);
        resetButton.setVisibility(map.isEmpty() && axisMap.isEmpty() ? View.GONE : View.VISIBLE);
        mappingList.addView(row(getString(R.string.controller_connect_as),
                connectAsName(map.connectAs()), v -> chooseConnectAs()));
        if (!axisMap.isEmpty()) {
            mappingList.addView(row(getString(R.string.controller_axes_title),
                    getString(R.string.controller_axes_configured), v -> chooseAxis()));
        }
        if (map.entries().isEmpty()) {
            mappingList.addView(row(getString(R.string.controller_mapping_none), null, null));
            return;
        }
        for (Map.Entry<Integer, Integer> entry : map.entries().entrySet()) {
            int source = entry.getKey();
            mappingList.addView(row(buttonName(source),
                    getString(R.string.controller_mapping_row, targetName(entry.getValue())),
                    v -> chooseTarget(source)));
        }
    }

    // Two-line rows with dividers, matching the settings list
    private View row(String title, String summary, View.OnClickListener onClick) {
        float density = getResources().getDisplayMetrics().density;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(14 * density);
        row.setPadding(0, padding, 0, padding);
        TextView titleView = new TextView(this);
        titleView.setTextAppearance(this, R.style.TextAppearance_Nightjar_Body);
        titleView.setTextColor(primaryTextColor());
        titleView.setText(title);
        row.addView(titleView);
        if (summary != null) {
            TextView summaryView = new TextView(this);
            summaryView.setTextAppearance(this, R.style.TextAppearance_Nightjar_Supporting);
            summaryView.setText(summary);
            row.addView(summaryView);
            TypedArray attrs = obtainStyledAttributes(new int[] {android.R.attr.selectableItemBackground});
            row.setBackground(attrs.getDrawable(0));
            attrs.recycle();
            row.setOnClickListener(onClick);
            row.setFocusable(true);
            row.setMinimumHeight(Math.round(48 * density));
            ViewCompat.setScreenReaderFocusable(row, true);
        }
        LinearLayout wrapper = new LinearLayout(this);
        wrapper.setOrientation(LinearLayout.VERTICAL);
        wrapper.addView(row);
        View divider = new View(this);
        divider.setBackgroundColor(com.google.android.material.color.MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOutlineVariant, 0));
        wrapper.addView(divider, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                Math.max(1, Math.round(density))));
        return wrapper;
    }

    private int primaryTextColor() {
        return com.limelight.ui.AppThemePalette.getCurrent(this).getPrimaryTextColor();
    }

    private void chooseConnectAs() {
        if (deviceKey == null) return;
        byte[] choices = ControllerButtonMap.CONNECT_AS_CHOICES;
        CharSequence[] labels = new CharSequence[choices.length];
        int selected = 0;
        for (int i = 0; i < choices.length; i++) {
            labels[i] = connectAsName(choices[i]);
            if (choices[i] == map.connectAs()) selected = i;
        }
        UiHelper.showDialog(this, new NavigationDialogBuilder(this).setTitle(R.string.controller_connect_as)
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    map.setConnectAs(choices[which]);
                    map.save(this, deviceKey); refresh(); dialog.dismiss();
                }).setNegativeButton(android.R.string.cancel, null).create());
    }

    private String connectAsName(byte type) {
        switch (type) {
            // An Xbox pad has no motion or touchpad, so a pad pinned as Xbox leaves them out
            case ControllerButtonMap.CONNECT_AS_XBOX: return getString(R.string.controller_connect_as_xbox_summary);
            case ControllerButtonMap.CONNECT_AS_PLAYSTATION: return getString(R.string.controller_connect_as_playstation);
            case ControllerButtonMap.CONNECT_AS_NINTENDO: return getString(R.string.controller_connect_as_nintendo);
            case ControllerButtonMap.CONNECT_AS_STEAM: return getString(R.string.controller_connect_as_steam);
            default: return getString(R.string.controller_connect_as_automatic);
        }
    }

    private void chooseAxis() {
        if (deviceKey == null) return;
        String[] names = getResources().getStringArray(R.array.controller_axes);
        UiHelper.showDialog(this, new NavigationDialogBuilder(this).setTitle(R.string.controller_axes_title)
                .setItems(names, (dialog, which) -> {
                    if (which < 6) chooseAxisSource(which);
                    else chooseDpadTarget(which - 6);
                }).setNegativeButton(android.R.string.cancel, null).create());
    }

    private void chooseAxisSource(int destination) {
        String[] names = getResources().getStringArray(R.array.controller_axes);
        boolean stick = destination < 4;
        int first = stick ? 0 : 4, count = stick ? 4 : 2;
        String[] choices = new String[1 + count * (stick ? 2 : 1)];
        choices[0] = getString(R.string.controller_mapping_disabled);
        int selected = 0;
        for (int i = 0; i < count; i++) {
            choices[1 + i] = names[first + i];
            if (stick) choices[1 + count + i] = getString(R.string.controller_axes_inverted, names[first + i]);
            if (axisMap.source(destination) == first + i) selected = 1 + i + (axisMap.inverted(destination) ? count : 0);
        }
        UiHelper.showDialog(this, new NavigationDialogBuilder(this)
                .setTitle(getString(R.string.controller_axes_source, names[destination]))
                .setSingleChoiceItems(choices, selected, (dialog, which) -> {
                    axisMap.setAxis(destination, which == 0 ? -1 : first + (which - 1) % count, which > count);
                    axisMap.save(this, deviceKey); refresh(); dialog.dismiss();
                }).setNegativeButton(android.R.string.cancel, null).create());
    }

    private void chooseDpadTarget(int direction) {
        String[] labels = getResources().getStringArray(R.array.controller_dpad_targets);
        int selected = 0;
        for (int i = 0; i < ControllerAxisMap.DPAD_TARGETS.length; i++)
            if (axisMap.dpadTarget(direction) == ControllerAxisMap.DPAD_TARGETS[i]) selected = i;
        UiHelper.showDialog(this, new NavigationDialogBuilder(this)
                .setTitle(getResources().getStringArray(R.array.controller_axes)[direction + 6])
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    axisMap.setDpad(direction, ControllerAxisMap.DPAD_TARGETS[which]);
                    axisMap.save(this, deviceKey); refresh(); dialog.dismiss();
                }).setNegativeButton(android.R.string.cancel, null).create());
    }

    private int accentColor() {
        return com.limelight.ui.AppThemePalette.getCurrent(this).accent;
    }

    private static boolean isControllerEvent(KeyEvent event) {
        int source = event.getSource();
        if ((source & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                (source & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK) {
            return true;
        }
        InputDevice dev = event.getDevice();
        return dev != null &&
                ((dev.getSources() & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                        (dev.getSources() & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK) &&
                ControllerButtonMap.isScanCodeSource(
                        ControllerButtonMap.sourceForKey(event.getKeyCode(), event.getScanCode()));
    }

    private boolean selectForPreview(InputDevice device, boolean pressed) {
        if (device == null || device.isVirtual()) return false;
        if (device.getId() == previewId) return true;
        // A second controller's stick drift must never switch which model gets edited.
        if (!pressed && previewId != Integer.MIN_VALUE) return false;
        String key = ControllerButtonMap.deviceKey(device.getVendorId(), device.getProductId(), device.getName());
        if (!key.equals(deviceKey)) {
            if (!pressed) return false;
            select(device.getVendorId(), device.getProductId(), device.getName());
            refresh();
        }
        previewId = device.getId();
        return true;
    }

    @Override public boolean dispatchGenericMotionEvent(android.view.MotionEvent event) {
        if (!capturing && event.isFromSource(InputDevice.SOURCE_JOYSTICK) &&
                selectForPreview(event.getDevice(), false)) {
            studio.observe(event);
        }
        return super.dispatchGenericMotionEvent(event);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if ((event.getFlags() & KeyEvent.FLAG_FALLBACK) != 0) {
            return capturing || super.dispatchKeyEvent(event);
        }
        int source = ControllerButtonMap.sourceForKey(event.getKeyCode(), event.getScanCode());
        boolean chooseDevice = event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0 &&
                ControllerButtonMap.isRemappableSource(source) && source != KeyEvent.KEYCODE_BUTTON_A &&
                source != KeyEvent.KEYCODE_BUTTON_B;
        if (!capturing && isControllerEvent(event) && selectForPreview(event.getDevice(), chooseDevice)) {
            studio.observe(event);
        }
        if (capturing && (event.getKeyCode() == KeyEvent.KEYCODE_BACK || event.getKeyCode() == KeyEvent.KEYCODE_ESCAPE)) {
            if (event.getAction() == KeyEvent.ACTION_UP) {
                setCapturing(false);
                refresh();
            }
            return true;
        }
        if (!capturing || !isControllerEvent(event) || !ControllerButtonMap.isRemappableSource(source)) {
            return super.dispatchKeyEvent(event);
        }
        // Act on release so the press cannot leak into the dialog that opens next
        if (event.getAction() == KeyEvent.ACTION_UP) {
            setCapturing(false);
            InputDevice device = event.getDevice();
            if (device != null) {
                select(device.getVendorId(), device.getProductId(), device.getName());
            }
            else {
                select(0, 0, null);
            }
            refresh();
            chooseTarget(source);
        }
        return true;
    }

    private void chooseTarget(int source) {
        // The button itself is offered once, as the default entry
        int[] targets = new int[ControllerButtonMap.TARGETS.length];
        int count = 0;
        for (int target : ControllerButtonMap.TARGETS) {
            if (target != source) {
                targets[count++] = target;
            }
        }
        CharSequence[] labels = new CharSequence[count + 2];
        labels[0] = getString(R.string.controller_mapping_default, buttonName(source));
        for (int i = 0; i < count; i++) {
            labels[i + 1] = targetName(targets[i]);
        }
        final int keyboardIndex = count + 1;
        labels[keyboardIndex] = "Keyboard Key…";
        UiHelper.showDialog(this, new NavigationDialogBuilder(this)
                .setTitle(getString(R.string.controller_mapping_choose, buttonName(source)))
                .setItems(labels, (dialog, which) -> {
                    if (which == 0) {
                        map.remove(source);
                        map.save(this, deviceKey);
                        refresh();
                    } else if (which == keyboardIndex) {
                        chooseKeyboardKey(source);
                    } else {
                        map.put(source, targets[which - 1]);
                        map.save(this, deviceKey);
                        refresh();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .create());
    }

    private static final int[] KEYBOARD_KEY_CHOICES = {
            // F13-F24 first (most useful for OBS, Discord, Steam, custom host hotkeys)
            KeyEvent.KEYCODE_F13, KeyEvent.KEYCODE_F14, KeyEvent.KEYCODE_F15, KeyEvent.KEYCODE_F16,
            KeyEvent.KEYCODE_F17, KeyEvent.KEYCODE_F18, KeyEvent.KEYCODE_F19, KeyEvent.KEYCODE_F20,
            KeyEvent.KEYCODE_F21, KeyEvent.KEYCODE_F22, KeyEvent.KEYCODE_F23, KeyEvent.KEYCODE_F24,
            // F1-F12
            KeyEvent.KEYCODE_F1, KeyEvent.KEYCODE_F2, KeyEvent.KEYCODE_F3, KeyEvent.KEYCODE_F4,
            KeyEvent.KEYCODE_F5, KeyEvent.KEYCODE_F6, KeyEvent.KEYCODE_F7, KeyEvent.KEYCODE_F8,
            KeyEvent.KEYCODE_F9, KeyEvent.KEYCODE_F10, KeyEvent.KEYCODE_F11, KeyEvent.KEYCODE_F12,
            // Common & navigation keys
            KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_FORWARD_DEL, KeyEvent.KEYCODE_INSERT,
            KeyEvent.KEYCODE_SYSRQ, KeyEvent.KEYCODE_BREAK,
            KeyEvent.KEYCODE_MOVE_HOME, KeyEvent.KEYCODE_MOVE_END,
            KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_PAGE_DOWN,
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            // Modifiers
            KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_SHIFT_LEFT,
            KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_META_LEFT,
            KeyEvent.KEYCODE_CTRL_RIGHT, KeyEvent.KEYCODE_SHIFT_RIGHT, KeyEvent.KEYCODE_ALT_RIGHT,
            // Letters A-Z
            KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_B, KeyEvent.KEYCODE_C, KeyEvent.KEYCODE_D,
            KeyEvent.KEYCODE_E, KeyEvent.KEYCODE_F, KeyEvent.KEYCODE_G, KeyEvent.KEYCODE_H,
            KeyEvent.KEYCODE_I, KeyEvent.KEYCODE_J, KeyEvent.KEYCODE_K, KeyEvent.KEYCODE_L,
            KeyEvent.KEYCODE_M, KeyEvent.KEYCODE_N, KeyEvent.KEYCODE_O, KeyEvent.KEYCODE_P,
            KeyEvent.KEYCODE_Q, KeyEvent.KEYCODE_R, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_T,
            KeyEvent.KEYCODE_U, KeyEvent.KEYCODE_V, KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_X,
            KeyEvent.KEYCODE_Y, KeyEvent.KEYCODE_Z,
            // Digits 0-9
            KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_3,
            KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_7,
            KeyEvent.KEYCODE_8, KeyEvent.KEYCODE_9
    };

    private void chooseKeyboardKey(int source) {
        CharSequence[] labels = new CharSequence[KEYBOARD_KEY_CHOICES.length];
        int current = map.map(source);
        int selected = -1;
        for (int i = 0; i < KEYBOARD_KEY_CHOICES.length; i++) {
            int kc = KEYBOARD_KEY_CHOICES[i];
            labels[i] = keyboardKeyLabel(kc);
            if (ControllerButtonMap.isKeyTarget(current) && ControllerButtonMap.keyCodeOf(current) == kc) {
                selected = i;
            }
        }
        UiHelper.showDialog(this, new NavigationDialogBuilder(this)
                .setTitle("Map " + buttonName(source) + " to Keyboard Key")
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    map.put(source, ControllerButtonMap.keyTarget(KEYBOARD_KEY_CHOICES[which]));
                    map.save(this, deviceKey);
                    refresh();
                    dialog.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .create());
    }

    private static String keyboardKeyLabel(int keyCode) {
        if (keyCode >= KeyEvent.KEYCODE_F13 && keyCode <= KeyEvent.KEYCODE_F24) {
            return "F" + (13 + (keyCode - KeyEvent.KEYCODE_F13));
        }
        if (keyCode >= KeyEvent.KEYCODE_F1 && keyCode <= KeyEvent.KEYCODE_F12) {
            return "F" + (1 + (keyCode - KeyEvent.KEYCODE_F1));
        }
        switch (keyCode) {
            case KeyEvent.KEYCODE_ESCAPE: return "Esc";
            case KeyEvent.KEYCODE_TAB: return "Tab";
            case KeyEvent.KEYCODE_ENTER: return "Enter";
            case KeyEvent.KEYCODE_SPACE: return "Space";
            case KeyEvent.KEYCODE_DEL: return "Backspace";
            case KeyEvent.KEYCODE_FORWARD_DEL: return "Delete";
            case KeyEvent.KEYCODE_INSERT: return "Insert";
            case KeyEvent.KEYCODE_SYSRQ: return "Print Screen";
            case KeyEvent.KEYCODE_BREAK: return "Pause";
            case KeyEvent.KEYCODE_MOVE_HOME: return "Home";
            case KeyEvent.KEYCODE_MOVE_END: return "End";
            case KeyEvent.KEYCODE_PAGE_UP: return "Page Up";
            case KeyEvent.KEYCODE_PAGE_DOWN: return "Page Down";
            case KeyEvent.KEYCODE_DPAD_UP: return "Arrow Up";
            case KeyEvent.KEYCODE_DPAD_DOWN: return "Arrow Down";
            case KeyEvent.KEYCODE_DPAD_LEFT: return "Arrow Left";
            case KeyEvent.KEYCODE_DPAD_RIGHT: return "Arrow Right";
            case KeyEvent.KEYCODE_CTRL_LEFT: return "Left Ctrl";
            case KeyEvent.KEYCODE_SHIFT_LEFT: return "Left Shift";
            case KeyEvent.KEYCODE_ALT_LEFT: return "Left Alt";
            case KeyEvent.KEYCODE_META_LEFT: return "Left Win";
            case KeyEvent.KEYCODE_CTRL_RIGHT: return "Right Ctrl";
            case KeyEvent.KEYCODE_SHIFT_RIGHT: return "Right Shift";
            case KeyEvent.KEYCODE_ALT_RIGHT: return "Right Alt";
            default: {
                String raw = KeyEvent.keyCodeToString(keyCode);
                return raw.startsWith("KEYCODE_") ? raw.substring(8) : raw;
            }
        }
    }

    private String targetName(int keyCode) {
        if (keyCode == ControllerButtonMap.DISABLED) {
            return getString(R.string.controller_mapping_disabled);
        }
        if (ControllerButtonMap.isKeyTarget(keyCode)) {
            return "Key: " + keyboardKeyLabel(ControllerButtonMap.keyCodeOf(keyCode));
        }
        return buttonName(keyCode);
    }

    private String buttonName(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_BUTTON_A: return "A";
            case KeyEvent.KEYCODE_BUTTON_B: return "B";
            case KeyEvent.KEYCODE_BUTTON_C: return "C";
            case KeyEvent.KEYCODE_BUTTON_X: return "X";
            case KeyEvent.KEYCODE_BUTTON_Y: return "Y";
            case KeyEvent.KEYCODE_BUTTON_Z: return "Z";
            case KeyEvent.KEYCODE_BUTTON_L1: return "LB";
            case KeyEvent.KEYCODE_BUTTON_R1: return "RB";
            case KeyEvent.KEYCODE_BUTTON_THUMBL: return getString(R.string.controller_button_left_stick);
            case KeyEvent.KEYCODE_BUTTON_THUMBR: return getString(R.string.controller_button_right_stick);
            case KeyEvent.KEYCODE_BUTTON_START: return getString(R.string.controller_button_start);
            case KeyEvent.KEYCODE_BUTTON_SELECT: return getString(R.string.controller_button_select);
            case KeyEvent.KEYCODE_BUTTON_MODE: return getString(R.string.controller_button_guide);
            case ControllerButtonMap.TARGET_TOUCHPAD: return getString(R.string.controller_button_touchpad);
            case KeyEvent.KEYCODE_MEDIA_RECORD:
            case ControllerButtonMap.TARGET_MISC: return getString(R.string.controller_button_misc);
            case ControllerButtonMap.TARGET_PADDLE1: return getString(R.string.controller_button_paddle, 1);
            case ControllerButtonMap.TARGET_PADDLE2: return getString(R.string.controller_button_paddle, 2);
            case ControllerButtonMap.TARGET_PADDLE3: return getString(R.string.controller_button_paddle, 3);
            case ControllerButtonMap.TARGET_PADDLE4: return getString(R.string.controller_button_paddle, 4);
            default:
                if (keyCode >= KeyEvent.KEYCODE_BUTTON_1 && keyCode <= KeyEvent.KEYCODE_BUTTON_16) {
                    return getString(R.string.controller_button_number, keyCode - KeyEvent.KEYCODE_BUTTON_1 + 1);
                }
                int scanCode = ControllerButtonMap.scanCodeOf(keyCode);
                if (scanCode != 0) {
                    switch (scanCode) {
                        case 306: return "C";
                        case 309: return "Z";
                        case 0x2c0: return "L4";
                        case 0x2c1: return "R4";
                        default:
                            return getString(R.string.controller_button_scan,
                                    String.format(java.util.Locale.ROOT, "0x%x", scanCode));
                    }
                }
                return KeyEvent.keyCodeToString(keyCode);
        }
    }
}
