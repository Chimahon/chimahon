package desktopand.webkit;

import android.util.Log;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceResponse;
import java.io.ByteArrayInputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Exposes Java objects registered with WebView.addJavascriptInterface to page
 * JavaScript via synchronous XHR to a unique synthetic `.invalid` origin
 * intercepted by WebResourceRequested (zero network traffic). WebKitGTK can't
 * intercept requests, so prompt() is used there.
 */
public final class JavascriptBridge {
    public final String url = "https://" + UUID.randomUUID() + ".invalid/";
    private final Map<String, Object> objects = new ConcurrentHashMap<>();
    private final String send = System.getProperty("os.name").equals("Linux")
            ? "const prompt = window.prompt.bind(window);"
                    + "const send = body => prompt('" + url + "', body);"
            : "const send = body => { const request = new XMLHttpRequest();"
                    + "request.open('POST', '" + url + "', false); request.send(body); return request.responseText; };";

    public String add(String name, Object object) {
        objects.put(name, object);
        JSONArray methods = new JSONArray();
        for (Method method : object.getClass().getMethods()) {
            if (method.isAnnotationPresent(JavascriptInterface.class)) {
                methods.put(method.getName());
            }
        }
        return "(() => { " + send + "const object = {}; for (const method of " + methods + ") object[method] = (...args) => {"
                + "const response = send(JSON.stringify([" + JSONObject.quote(name) + ", method, args]));"
                + "return response ? JSON.parse(response) : undefined; };"
                + "window[" + JSONObject.quote(name) + "] = object; })()";
    }

    public void remove(String name) {
        objects.remove(name);
    }

    public WebResourceResponse call(String request) {
        String result = "";
        try {
            JSONArray call = new JSONArray(request);
            Object object = objects.get(call.getString(0));
            if (object != null) {
                result = invoke(object, call.getString(1), call.getJSONArray(2));
            }
        } catch (InvocationTargetException e) {
            Log.e("WebView", "Javascript interface failed", e.getCause());
        } catch (Exception e) {
            Log.e("WebView", "Javascript interface failed", e);
        }
        return new WebResourceResponse(
                "text/plain",
                "utf-8",
                200,
                "OK",
                Map.of("Access-Control-Allow-Origin", "*"),
                new ByteArrayInputStream(result.getBytes(StandardCharsets.UTF_8)));
    }

    private static String invoke(Object object, String name, JSONArray args) throws Exception {
        for (Method method : object.getClass().getMethods()) {
            if (!method.getName().equals(name) || method.getParameterCount() != args.length()
                    || !method.isAnnotationPresent(JavascriptInterface.class)) {
                continue;
            }
            Class<?>[] types = method.getParameterTypes();
            Object[] values = new Object[types.length];
            for (int i = 0; i < types.length; i++) {
                values[i] = convert(args.opt(i), types[i]);
            }
            method.setAccessible(true);
            Object result = method.invoke(object, values);
            if (result == null) return "";
            return result instanceof Number || result instanceof Boolean
                    ? result.toString()
                    : JSONObject.quote(result.toString());
        }
        return "";
    }

    private static Object convert(Object value, Class<?> type) {
        boolean missing = value == null || value == JSONObject.NULL;
        if (type == boolean.class) return Boolean.TRUE.equals(value);
        if (type.isPrimitive()) {
            Number number = value instanceof Number ? (Number) value : 0;
            if (type == int.class) return number.intValue();
            if (type == long.class) return number.longValue();
            if (type == float.class) return number.floatValue();
            return number.doubleValue();
        }
        return missing ? null : value.toString();
    }
}
