package com.oriel.shop;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * An app with a form to sign in, or for a new account. In Java, because its process has no libraries of
 * Kotlin.
 */
public class ShopActivity extends Activity {
    private static final int EDGE = 48;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        boolean isNew = getIntent().getBooleanExtra("new", false);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(EDGE, 4 * EDGE, EDGE, EDGE);
        TextView title = new TextView(this);
        title.setText(isNew ? "Create account" : "Welcome back");
        title.setTextSize(24);
        EditText email = field("Email", InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        EditText password =
            field(isNew ? "New password" : "Password", InputType.TYPE_TEXT_VARIATION_PASSWORD);
        Button send = new Button(this);
        send.setText(isNew ? "Sign up" : "Sign in");
        // Otherwise, old versions show it in capitals, also to who looks for it.
        send.setAllCaps(false);
        send.setOnClickListener(view -> {
            TextView done = new TextView(this);
            done.setPadding(EDGE, 4 * EDGE, EDGE, EDGE);
            done.setText("Hello " + email.getText() + " " + password.getText());
            // The form is gone, which is when Android asks whether to save it.
            setContentView(done);
        });
        form.addView(title);
        form.addView(email);
        form.addView(password);
        form.addView(send);
        setContentView(form);
    }

    private EditText field(String hint, int variation) {
        EditText field = new EditText(this);
        field.setHint(hint);
        field.setSingleLine();
        field.setInputType(InputType.TYPE_CLASS_TEXT | variation);
        return field;
    }
}
