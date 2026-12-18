package com.fixkeys.keyboard;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Sends text to the free public LanguageTool service and applies its suggestions.
 * No account or key is needed. Free limits: about 20 checks per minute, 20 000 characters per check.
 */
final class GrammarClient {

    static final int MAX_CHARS = 18000;

    private static final String ENDPOINT = "https://api.languagetool.org/v2/check";

    static final class Result {
        final String text;
        final int fixes;

        Result(String text, int fixes) {
            this.text = text;
            this.fixes = fixes;
        }
    }

    private static final class Fix {
        final int offset;
        final int length;
        final String replacement;

        Fix(int offset, int length, String replacement) {
            this.offset = offset;
            this.length = length;
            this.replacement = replacement;
        }
    }

    private GrammarClient() {
    }

    /** Blocking network call: never run it on the main thread. */
    static Result fix(String text) throws Exception {
        String body = "language=en-US&text=" + URLEncoder.encode(text, "UTF-8");
        HttpURLConnection conn = (HttpURLConnection) new URL(ENDPOINT).openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(12000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
            conn.setRequestProperty("Accept", "application/json");
            try (OutputStream out = conn.getOutputStream()) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
            int code = conn.getResponseCode();
            if (code != 200) {
                throw new IOException("HTTP " + code);
            }
            String json;
            try (InputStream in = conn.getInputStream()) {
                json = readAll(in);
            }
            return apply(text, json);
        } finally {
            conn.disconnect();
        }
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int n;
        while ((n = in.read(chunk)) != -1) {
            buf.write(chunk, 0, n);
        }
        return new String(buf.toByteArray(), StandardCharsets.UTF_8);
    }

    private static Result apply(String text, String json) throws Exception {
        JSONArray matches = new JSONObject(json).getJSONArray("matches");
        List<Fix> fixes = new ArrayList<>();
        for (int i = 0; i < matches.length(); i++) {
            JSONObject m = matches.getJSONObject(i);
            int offset = m.getInt("offset");
            int length = m.getInt("length");
            JSONArray replacements = m.optJSONArray("replacements");
            if (replacements == null || replacements.length() == 0) {
                continue;
            }
            if (offset < 0 || length <= 0 || offset + length > text.length()) {
                continue;
            }
            if (isProbablyName(text, offset, m)) {
                continue;
            }
            String value = replacements.getJSONObject(0).optString("value", null);
            if (value == null) {
                continue;
            }
            fixes.add(new Fix(offset, length, value));
        }

        // Apply from the end of the text so earlier positions stay valid.
        Collections.sort(fixes, (a, b) -> Integer.compare(b.offset, a.offset));
        StringBuilder out = new StringBuilder(text);
        int lastStart = Integer.MAX_VALUE;
        int applied = 0;
        for (Fix f : fixes) {
            if (f.offset + f.length > lastStart) {
                continue; // overlaps a fix that was already applied
            }
            out.replace(f.offset, f.offset + f.length, f.replacement);
            lastStart = f.offset;
            applied++;
        }
        return new Result(out.toString(), applied);
    }

    /** A capitalised word the dictionary does not know is usually a name: leave it alone. */
    private static boolean isProbablyName(String text, int offset, JSONObject match) {
        JSONObject rule = match.optJSONObject("rule");
        String issueType = rule == null ? "" : rule.optString("issueType", "");
        if (!"misspelling".equals(issueType)) {
            return false;
        }
        return Character.isUpperCase(text.charAt(offset));
    }
}
