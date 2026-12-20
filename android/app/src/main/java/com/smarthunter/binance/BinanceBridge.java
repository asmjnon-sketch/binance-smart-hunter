package com.smarthunter.binance;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public final class BinanceBridge {
    private static final String PREFS = "binance_credentials_v1";
    private static final String KEY_ALIAS = "smart_hunter_api_key_encryption";
    private static final String BASE = "https://api.binance.com";
    private static final BigDecimal MAX_ORDER = new BigDecimal("10");
    private final Context context;
    private final WebView webView;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    public BinanceBridge(Context context, WebView webView) {
        this.context = context.getApplicationContext();
        this.webView = webView;
    }

    @JavascriptInterface
    public boolean hasCredentials() {
        SharedPreferences p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return p.contains("key") && p.contains("secret");
    }

    @JavascriptInterface
    public boolean saveCredentials(String apiKey, String secret) {
        try {
            if (apiKey == null || secret == null || apiKey.trim().isEmpty() || secret.trim().isEmpty()) return false;
            if (apiKey.length() > 256 || secret.length() > 256) return false;
            String encKey = encrypt(apiKey.trim());
            String encSecret = encrypt(secret.trim());
            return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString("key", encKey).putString("secret", encSecret).commit();
        } catch (Exception e) {
            return false;
        }
    }

    @JavascriptInterface
    public boolean clearCredentials() {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove("key").remove("secret").commit();
    }

    @JavascriptInterface
    public String getRemainingBudget() {
        try {
            String spent = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("spent", "0");
            BigDecimal remaining = MAX_ORDER.subtract(new BigDecimal(spent));
            return remaining.signum() > 0 ? remaining.stripTrailingZeros().toPlainString() : "0";
        } catch (Exception e) { return "0"; }
    }

    @JavascriptInterface
    public boolean resetRiskBudget() {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("spent", "0").commit();
    }

    @JavascriptInterface
    public void testConnection(String callbackId) {
        executor.execute(() -> {
            try {
                JSONObject account = signedRequest("GET", "/api/v3/account", new ArrayList<>());
                boolean canTrade = account.optBoolean("canTrade", false);
                JSONObject status = new JSONObject(); status.put("canTrade", canTrade);
                emit(callbackId, true, canTrade ? "تم الاتصال؛ صلاحية التداول متاحة." : "تم الاتصال، لكن Binance لا يتيح التداول لهذا المفتاح.", status);
            } catch (Exception e) {
                emit(callbackId, false, safeMessage(e), null);
            }
        });
    }

    @JavascriptInterface
    public void placeProtectedBuy(String symbol, String amountText, String targetText, String stopText, String callbackId) {
        executor.execute(() -> {
            JSONObject result = new JSONObject();
            try {
                if (symbol == null || !symbol.matches("[A-Z0-9]{2,20}USDT")) throw new Exception("يسمح فقط بأزواج Spot المنتهية بـ USDT.");
                BigDecimal amount = new BigDecimal(amountText);
                BigDecimal target = new BigDecimal(targetText);
                BigDecimal stop = new BigDecimal(stopText);
                if (amount.compareTo(new BigDecimal("5")) < 0 || amount.compareTo(MAX_ORDER) > 0)
                    throw new Exception("قيمة الصفقة يجب أن تكون بين 5 و10 USDT.");
                BigDecimal market = publicPrice(symbol);
                if (target.compareTo(market) <= 0 || stop.compareTo(market) >= 0 || stop.signum() <= 0)
                    throw new Exception("تغير السعر؛ لم يتم إرسال الأمر. أعد الفحص.");
                SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                BigDecimal alreadySpent = new BigDecimal(prefs.getString("spent", "0"));
                if (alreadySpent.add(amount).compareTo(MAX_ORDER) > 0)
                    throw new Exception("تم استهلاك ميزانية المخاطرة المحددة بـ10 USDT. أغلق الصفقة السابقة وراجع حسابك ثم أعد ضبط الميزانية يدوياً.");
                // Reserve the budget before sending the market order. If the network times out,
                // do not allow a second buy until the user checks Binance and resets manually.
                if (!prefs.edit().putString("spent", alreadySpent.add(amount).toPlainString()).commit())
                    throw new Exception("تعذر تثبيت حد المخاطرة محلياً؛ لم نرسل أمر الشراء.");
                List<String> buyParams = new ArrayList<>();
                add(buyParams, "symbol", symbol);
                add(buyParams, "side", "BUY");
                add(buyParams, "type", "MARKET");
                add(buyParams, "quoteOrderQty", amount.stripTrailingZeros().toPlainString());
                add(buyParams, "newOrderRespType", "FULL");
                JSONObject buy = signedRequest("POST", "/api/v3/order", buyParams);
                BigDecimal executed = new BigDecimal(buy.optString("executedQty", "0"));
                if (executed.signum() <= 0) throw new Exception("لم يؤكد Binance تنفيذ كمية شراء؛ تحقق من سجل الأوامر قبل أي محاولة أخرى.");
                result.put("buy", buy);
                result.put("buyExecuted", true);
                BigDecimal fresh = publicPrice(symbol);
                if (target.compareTo(fresh) <= 0 || stop.compareTo(fresh) >= 0) {
                    result.put("buy", buy);
                    result.put("protection", "NOT_PLACED_PRICE_MOVED");
                    emit(callbackId, true, "تم تنفيذ الشراء، لكن السعر تحرك ولم يعد وقف الخسارة والهدف صالحين؛ لا توجد حماية OCO. افتح Binance فوراً لمراجعة الأصل وإغلاقه أو وضع أوامر حماية.", result);
                    return;
                }
                JSONObject info = publicExchangeInfo(symbol);
                BigDecimal step = filterValue(info, "LOT_SIZE", "stepSize");
                BigDecimal tick = filterValue(info, "PRICE_FILTER", "tickSize");
                BigDecimal qty = roundDown(executed, step);
                BigDecimal tp = roundDown(target, tick);
                BigDecimal sl = roundDown(stop, tick);
                
                if (qty.signum() <= 0 || tp.compareTo(fresh) <= 0 || fresh.compareTo(sl) <= 0)
                    throw new Exception("تم الشراء لكن تعذر ضبط مقاسات أو أسعار أمر الحماية. راجع Binance فوراً.");
                List<String> ocoParams = new ArrayList<>();
                add(ocoParams, "symbol", symbol);
                add(ocoParams, "side", "SELL");
                add(ocoParams, "quantity", qty.stripTrailingZeros().toPlainString());
                add(ocoParams, "aboveType", "LIMIT_MAKER");
                add(ocoParams, "abovePrice", tp.stripTrailingZeros().toPlainString());
                add(ocoParams, "belowType", "STOP_LOSS");
                add(ocoParams, "belowStopPrice", sl.stripTrailingZeros().toPlainString());
                JSONObject oco = signedRequest("POST", "/api/v3/orderList/oco", ocoParams);
                result.put("buy", buy);
                result.put("oco", oco);
                result.put("quantityProtected", qty.toPlainString());
                emit(callbackId, true, "تم الشراء وإرسال أمر OCO للهدف ووقف الخسارة. تحقق من ظهور الأمرين المفتوحين في Binance.", result);
            } catch (Exception e) {
                String message = result.optBoolean("buyExecuted") ? "تم تنفيذ الشراء لكن لم يكتمل إعداد الحماية؛ راجع Binance فوراً. التفاصيل: " + safeMessage(e) : safeMessage(e);
                emit(callbackId, false, message, result.length() == 0 ? null : result);
            }
        });
    }

    private JSONObject publicExchangeInfo(String symbol) throws Exception {
        return new JSONObject(http("GET", BASE + "/api/v3/exchangeInfo?symbol=" + enc(symbol), null, null));
    }

    private BigDecimal filterValue(JSONObject info, String type, String field) throws Exception {
        JSONArray a = info.getJSONArray("filters");
        for (int i = 0; i < a.length(); i++) {
            JSONObject f = a.getJSONObject(i);
            if (type.equals(f.optString("filterType"))) return new BigDecimal(f.getString(field));
        }
        throw new Exception("تعذر قراءة قواعد الكمية والسعر لهذا الزوج.");
    }

    private BigDecimal publicPrice(String symbol) throws Exception {
        JSONObject o = new JSONObject(http("GET", BASE + "/api/v3/ticker/price?symbol=" + enc(symbol), null, null));
        return new BigDecimal(o.getString("price"));
    }

    private JSONObject signedRequest(String method, String path, List<String> params) throws Exception {
        String apiKey = decrypt(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("key", ""));
        String secret = decrypt(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("secret", ""));
        if (apiKey.isEmpty() || secret.isEmpty()) throw new Exception("أدخل مفاتيح Binance من داخل التطبيق أولاً.");
        List<String> p = new ArrayList<>(params);
        add(p, "recvWindow", "5000");
        add(p, "timestamp", String.valueOf(System.currentTimeMillis()));
        String payload = join(p);
        String signature = hmac(payload, secret);
        String url = BASE + path + "?" + payload + "&signature=" + signature;
        return new JSONObject(http(method, url, apiKey, method.equals("POST") ? "" : null));
    }

    private String http(String method, String urlText, String apiKey, String body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(urlText).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(12000);
        c.setReadTimeout(15000);
        c.setRequestProperty("Accept", "application/json");
        if (apiKey != null) c.setRequestProperty("X-MBX-APIKEY", apiKey);
        if (body != null) {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            try (OutputStream os = c.getOutputStream()) { os.write(body.getBytes(StandardCharsets.UTF_8)); }
        }
        int code = c.getResponseCode();
        InputStream is = code >= 200 && code < 300 ? c.getInputStream() : c.getErrorStream();
        StringBuilder out = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line; while ((line = br.readLine()) != null) out.append(line);
        } finally { c.disconnect(); }
        if (code < 200 || code >= 300) throw new Exception("رفض Binance الطلب (" + code + "): " + out);
        return out.toString();
    }

    private static void add(List<String> p, String k, String v) throws Exception {
        p.add(URLEncoder.encode(k, "UTF-8") + "=" + URLEncoder.encode(v, "UTF-8"));
    }
    private static String join(List<String> p) { StringBuilder b = new StringBuilder(); for (String s : p) { if (b.length() > 0) b.append("&"); b.append(s); } return b.toString(); }
    private static String enc(String s) throws Exception { return URLEncoder.encode(s, "UTF-8"); }
    private static String hmac(String data, String secret) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] bytes = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        StringBuilder b = new StringBuilder();
        for (byte x : bytes) b.append(String.format("%02x", x & 0xff));
        return b.toString();
    }
    private static BigDecimal roundDown(BigDecimal value, BigDecimal step) {
        return value.divide(step, 0, RoundingMode.DOWN).multiply(step);
    }

    private String encrypt(String value) throws Exception {
        SecretKey key = getOrCreateKey();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key);
        byte[] encrypted = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
        byte[] iv = cipher.getIV();
        byte[] combined = new byte[iv.length + encrypted.length];
        System.arraycopy(iv, 0, combined, 0, iv.length);
        System.arraycopy(encrypted, 0, combined, iv.length, encrypted.length);
        return Base64.encodeToString(combined, Base64.NO_WRAP);
    }
    private String decrypt(String encoded) throws Exception {
        if (encoded == null || encoded.isEmpty()) return "";
        byte[] all = Base64.decode(encoded, Base64.NO_WRAP);
        byte[] iv = new byte[12];
        byte[] cipherText = new byte[all.length - iv.length];
        System.arraycopy(all, 0, iv, 0, iv.length);
        System.arraycopy(all, iv.length, cipherText, 0, cipherText.length);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), new GCMParameterSpec(128, iv));
        return new String(cipher.doFinal(cipherText), StandardCharsets.UTF_8);
    }
    private SecretKey getOrCreateKey() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(KEY_ALIAS)) return (SecretKey) ks.getKey(KEY_ALIAS, null);
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        kg.init(new KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build());
        return kg.generateKey();
    }

    private void emit(String id, boolean ok, String message, JSONObject data) {
        String js = "window.onBinanceResult && window.onBinanceResult(" + JSONObject.quote(id) + "," + ok + "," +
                JSONObject.quote(message) + "," + (data == null ? "null" : data.toString()) + ");";
        webView.post(() -> webView.evaluateJavascript(js, null));
    }
    private String safeMessage(Exception e) {
        String m = e.getMessage() == null ? "حدث خطأ غير معروف." : e.getMessage();
        return m.length() > 700 ? m.substring(0, 700) : m;
    }
}
