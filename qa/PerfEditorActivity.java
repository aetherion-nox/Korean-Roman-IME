package io.github.aetherionnox.koreanroman;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import io.github.aetherionnox.koreanroman.ime.RomanImeService;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;

import io.github.aetherionnox.koreanroman.dict.DictionaryStore;

/** Copied into disposable CI debug APKs only. */
public final class PerfEditorActivity extends Activity {
    private final Handler main = new Handler(Looper.getMainLooper());
    private String lastStatus = "";
    private EditText text;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        configure(getIntent());
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        DictionaryStore dictionary = DictionaryStore.getForAndroidIme(this);
        FrameLayout frame = new FrameLayout(this);
        text = new EditText(this);
        text.setInputType(InputType.TYPE_CLASS_TEXT);
        text.setHint("Korean Roman IME benchmark");
        frame.addView(text, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        setContentView(frame);
        text.requestFocus();
        main.post(new Runnable() {
            @Override public void run() {
                var s = dictionary.state();
                boolean ready = s.count() > 0 && s.error().isEmpty() && s.phase().isEmpty()
                    && !s.basicOnly() && !dictionary.isBusy();
                String status = (ready ? "READY" : "WAIT") + "|" + s.count() + "|" + s.phase()
                    + "|" + s.percent() + "|" + s.error();
                if (!status.equals(lastStatus)) {
                    lastStatus = status;
                    Log.i("RomanLatency", "EDITOR|" + status);
                }
                if (!ready) main.postDelayed(this, 1000);
            }
        });
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        configure(intent);
    }

    private void configure(Intent intent) {
        RomanImeService.perfCombine = intent.getBooleanExtra("combineBatches", false);
        Log.i("RomanLatency", "MODE|" + RomanImeService.perfCombine + "|" + intent.getIntExtra("modeTrial", 0));
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused && text != null) main.postDelayed(() -> {
            ((InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE))
                .showSoftInput(text, InputMethodManager.SHOW_IMPLICIT);
        }, 300);
    }

    @Override protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
