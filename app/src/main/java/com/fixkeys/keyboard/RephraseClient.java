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
import java.util.List;

/**
 * Asks a free AI service for three other ways to say the text.
 * With the user's own free Google key it uses Gemini; without a key it uses the
 * no-signup Pollinations service, which allows one reply every 45 seconds and is often down.
 */
final class RephraseClient {

    static final int MAX_CHARS = 1500;
    static final String PREFS = "settings";
    static final String PREF_GEMINI_KEY = "gemini_key";

    private static final String GEMINI_URL =
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-flash-latest:generateContent";
    private static final String POLLINATIONS_URL = "https://text.pollinations.ai/";

    private static final String PROMPT =
            "Rewrite the English text below in 3 different ways. Keep the meaning. "
                    + "Reply with exactly 3 lines and nothing else: no numbering, no quotes, "
                    + "no comments. Line 1: natural and correct. Line 2: polite and formal. "
                    + "Line 3: short and casual. Text: ";

    /** Thrown when the free service asks to wait before the next request. */
    static final class LimitException extends IOException {
        LimitException() {
            super("limit");
        }
    }

    private RephraseClient() {
    }

    /** Blocking network call: never run it on the main thread. */
    static List<String> variants(String text, String geminiKey) throws Exception {
        String prompt = PROMPT + text;
        String answer = geminiKey == null || geminiKey.trim().isEmpty()
                ? askPollinations(prompt)
                : askGemini(prompt, geminiKey.trim());
        List<String> lines = parseLines(answer);
        if (lines.isEmpty()) {
            throw new IOException("empty answer");
        }
        return lines;
    }

    private static String askGemini(String prompt, String key) throws Exception {
        JSONObject part = new JSONObject().put("text", prompt);
        JSONObject content = new JSONObject().put("parts", new JSONArray().put(part));
        String body = new JSONObject().put("contents", new JSONArray().put(content)).toString();

        HttpURLConnection conn = open(GEMINI_URL);
        try {
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("x-goog-api-key", key);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
            int code = conn.getResponseCode();
            if (code == 429) {
                throw new LimitException();
            }
            if (code != 200) {
                throw new IOException("HTTP " + code);
            }
            JSONObject json = new JSONObject(read(conn));
            return json.getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content").getJSONArray("parts")
                    .getJSONObject(0).getString("text");
        } finally {
            conn.disconnect();
        }
    }

    private static String askPollinations(String prompt) throws Exception {
        String encoded = URLEncoder.encode(prompt, "UTF-8").replace("+", "%20");
        HttpURLConnection conn = open(POLLINATIONS_URL + encoded);
        try {
            int code = conn.getResponseCode();
            if (code == 402 || code == 429) {
                throw new LimitException();
            }
            if (code != 200) {
                throw new IOException("HTTP " + code);
            }
            return read(conn);
        } finally {
            conn.disconnect();
        }
    }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(30000);
        return conn;
    }

    private static String read(HttpURLConnection conn) throws IOException {
        try (InputStream in = conn.getInputStream()) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int n;
            while ((n = in.read(chunk)) != -1) {
                buf.write(chunk, 0, n);
            }
            return new String(buf.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    /** Keeps up to three non-empty lines, without list numbers, bullets or quotes. */
    static List<String> parseLines(String answer) {
        List<String> out = new ArrayList<>();
        for (String raw : answer.split("\n")) {
            String line = raw.trim()
                    .replaceFirst("^(?:\\d+[.):]|[-*•])\\s*", "")
                    .replaceFirst("^(?i:line\\s*\\d+\\s*:)\\s*", "")
                    .trim();
            if (line.length() >= 2 && isQuote(line.charAt(0))
                    && isQuote(line.charAt(line.length() - 1))) {
                line = line.substring(1, line.length() - 1).trim();
            }
            if (!line.isEmpty()) {
                out.add(line);
            }
            if (out.size() == 3) {
                break;
            }
        }
        return out;
    }

    private static boolean isQuote(char c) {
        return c == '"' || c == '“' || c == '”' || c == '\'';
    }
}
