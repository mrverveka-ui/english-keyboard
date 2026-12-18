package com.fixkeys.keyboard;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** Setup screen: turn the keyboard on, pick it, and try it. */
public class MainActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        root.addView(text("English Fix Keyboard", 24));
        root.addView(text("Клавиатура, которая исправляет английский.\n", 16));

        root.addView(text("Шаг 1. Включи клавиатуру в настройках телефона.", 16));
        Button enable = new Button(this);
        enable.setText("Включить клавиатуру");
        enable.setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)));
        root.addView(enable);

        root.addView(text("\nШаг 2. Выбери «English Fix Keyboard».", 16));
        Button pick = new Button(this);
        pick.setText("Выбрать клавиатуру");
        pick.setOnClickListener(v -> {
            InputMethodManager imm =
                    (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.showInputMethodPicker();
            }
        });
        root.addView(pick);

        root.addView(text("\nШаг 3. Попробуй: напиши что-нибудь с ошибками и нажми "
                + "«Fix English» над клавишами.", 16));
        EditText test = new EditText(this);
        test.setHint("i has went to school yesterday");
        test.setMinLines(3);
        test.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        root.addView(test);

        root.addView(text("\nВарианты фраз (кнопка «Variants»). Без настройки работает "
                + "бесплатный сервис: один ответ раз в 45 секунд, и он бывает недоступен. "
                + "Чтобы работало надёжно, вставь сюда свой бесплатный ключ Google Gemini "
                + "(его выдают на aistudio.google.com) и нажми «Сохранить».", 14));
        final SharedPreferences prefs =
                getSharedPreferences(RephraseClient.PREFS, MODE_PRIVATE);
        final EditText keyField = new EditText(this);
        keyField.setHint("Ключ Gemini (необязательно)");
        keyField.setSingleLine(true);
        keyField.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        keyField.setText(prefs.getString(RephraseClient.PREF_GEMINI_KEY, ""));
        root.addView(keyField);
        Button save = new Button(this);
        save.setText("Сохранить");
        save.setOnClickListener(v -> {
            prefs.edit().putString(RephraseClient.PREF_GEMINI_KEY,
                    keyField.getText().toString().trim()).apply();
            Toast.makeText(this, "Сохранено", Toast.LENGTH_SHORT).show();
        });
        root.addView(save);

        root.addView(text("\nКак это работает: при нажатии «Fix English» текст из поля "
                + "отправляется через интернет в бесплатный сервис проверки LanguageTool, "
                + "и клавиатура подставляет исправления. При нажатии «Variants» текст "
                + "уходит в сервис вариантов. В полях для паролей обе кнопки "
                + "отключены. Кнопка «Undo» возвращает текст как был.\n\n"
                + "Чтобы печатать по-русски, нажми на клавишу с глобусом и выбери свою "
                + "обычную клавиатуру.", 14));

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);
    }

    private TextView text(String s, int sp) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        return t;
    }
}
