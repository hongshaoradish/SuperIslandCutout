package com.example.superislandcutout;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.Button;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 第三步：设置界面。
 *
 * 这个 Activity 只做三件事：读 SharedPreferences → 显示 → 写回 SharedPreferences。
 * 它不 Hook 任何东西，也不直接和 SystemUI 打交道；参数生效依赖 Hook 端（SystemUI 进程）
 * 下次启动时读取，所以保存后提示用户重启 SystemUI。
 */
public class SettingsActivity extends Activity {

    private SharedPreferences prefs;

    private Switch switchEnabled;
    private Switch switchDebug;
    private Switch switchAnchor;
    private Switch switchHeadsUp;
    private SeekBar seekExpandHeight;
    private SeekBar seekSideExtend;
    private SeekBar seekAnimDuration;
    private TextView textExpandHeightValue;
    private TextView textSideExtendValue;
    private TextView textAnimDurationValue;
    private IslandPreviewView preview;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        prefs = Prefs.open(this);

        switchEnabled = findViewById(R.id.switch_enabled);
        switchDebug = findViewById(R.id.switch_debug);
        switchAnchor = findViewById(R.id.switch_anchor);
        switchHeadsUp = findViewById(R.id.switch_heads_up);
        seekExpandHeight = findViewById(R.id.seek_expand_height);
        seekSideExtend = findViewById(R.id.seek_side_extend);
        seekAnimDuration = findViewById(R.id.seek_anim_duration);
        textExpandHeightValue = findViewById(R.id.text_expand_height_value);
        textSideExtendValue = findViewById(R.id.text_side_extend_value);
        textAnimDurationValue = findViewById(R.id.text_anim_duration_value);
        preview = findViewById(R.id.preview);

        configureSeekBar(seekExpandHeight,
                Prefs.MIN_EXPAND_HEIGHT_DP, Prefs.MAX_EXPAND_HEIGHT_DP);
        configureSeekBar(seekSideExtend,
                Prefs.MIN_SIDE_EXTEND_DP, Prefs.MAX_SIDE_EXTEND_DP);
        configureSeekBar(seekAnimDuration,
                Prefs.MIN_ANIM_DURATION_MS, Prefs.MAX_ANIM_DURATION_MS);

        bindValues(Prefs.read(prefs));

        seekExpandHeight.setOnSeekBarChangeListener(new SimpleSeekListener() {
            @Override
            public void onProgress(int value) {
                textExpandHeightValue.setText(getString(R.string.value_dp, value));
                updatePreview();
            }
        });
        seekSideExtend.setOnSeekBarChangeListener(new SimpleSeekListener() {
            @Override
            public void onProgress(int value) {
                textSideExtendValue.setText(getString(R.string.value_dp, value));
                updatePreview();
            }
        });
        seekAnimDuration.setOnSeekBarChangeListener(new SimpleSeekListener() {
            @Override
            public void onProgress(int value) {
                // 动画时长按步长取整，避免出现 317ms 这种数字
                int snapped = Prefs.clamp(
                        Math.round(value / (float) Prefs.ANIM_DURATION_STEP_MS)
                                * Prefs.ANIM_DURATION_STEP_MS,
                        Prefs.MIN_ANIM_DURATION_MS, Prefs.MAX_ANIM_DURATION_MS);
                textAnimDurationValue.setText(getString(R.string.value_ms, snapped));
            }
        });

        Button save = findViewById(R.id.button_save);
        save.setOnClickListener(v -> save());
    }

    private void bindValues(Prefs.Values values) {
        switchEnabled.setChecked(values.enabled);
        switchDebug.setChecked(values.showDebug);
        switchAnchor.setChecked(values.anchorTopLeft);
        switchHeadsUp.setChecked(values.headsUpTopLeft);

        seekExpandHeight.setProgress(values.expandHeightDp - Prefs.MIN_EXPAND_HEIGHT_DP);
        seekSideExtend.setProgress(values.sideExtendDp - Prefs.MIN_SIDE_EXTEND_DP);
        seekAnimDuration.setProgress(values.animDurationMs - Prefs.MIN_ANIM_DURATION_MS);

        textExpandHeightValue.setText(getString(R.string.value_dp, values.expandHeightDp));
        textSideExtendValue.setText(getString(R.string.value_dp, values.sideExtendDp));
        textAnimDurationValue.setText(getString(R.string.value_ms, values.animDurationMs));

        updatePreview();
    }

    /** SeekBar 的 progress 从 0 开始，所以整体平移 min，保证取值范围与 Prefs 一致。 */
    private static void configureSeekBar(SeekBar seekBar, int min, int max) {
        seekBar.setMax(max - min);
    }

    private Prefs.Values collectValues() {
        return new Prefs.Values(
                switchEnabled.isChecked(),
                seekExpandHeight.getProgress() + Prefs.MIN_EXPAND_HEIGHT_DP,
                seekSideExtend.getProgress() + Prefs.MIN_SIDE_EXTEND_DP,
                seekAnimDuration.getProgress() + Prefs.MIN_ANIM_DURATION_MS,
                switchDebug.isChecked(),
                switchAnchor.isChecked(),
                switchHeadsUp.isChecked());
    }

    private void updatePreview() {
        if (preview != null) {
            Prefs.Values values = collectValues();
            preview.setParams(values.expandHeightDp, values.sideExtendDp);
        }
    }

    private void save() {
        Prefs.Values values = collectValues();
        boolean ok = Prefs.write(prefs, values);
        Logs.log("settings saved from ui: " + values + " ok=" + ok);
        if (ok) {
            Toast.makeText(this, R.string.toast_saved, Toast.LENGTH_LONG).show();
        } else {
            Toast.makeText(this, R.string.toast_save_failed, Toast.LENGTH_LONG).show();
        }
    }

    /** 让三个 SeekBar 的监听器只关心「值变了」，不用重复写样板。 */
    private abstract static class SimpleSeekListener implements SeekBar.OnSeekBarChangeListener {
        abstract void onProgress(int value);

        @Override
        public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
            onProgress(progress);
        }

        @Override
        public void onStartTrackingTouch(SeekBar seekBar) {
        }

        @Override
        public void onStopTrackingTouch(SeekBar seekBar) {
        }
    }
}
