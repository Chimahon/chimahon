package desktopand.webkit;

import android.webkit.WebResourceResponse;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import org.cef.callback.CefCallback;
import org.cef.handler.CefResourceHandlerAdapter;
import org.cef.misc.IntRef;
import org.cef.misc.StringRef;
import org.cef.network.CefRequest;
import org.cef.network.CefResponse;

/** Answers a browser request with an Android response, which is produced on a background thread. */
public final class ResponseHandler extends CefResourceHandlerAdapter {
    private final Supplier<WebResourceResponse> supplier;
    private volatile WebResourceResponse response;

    public ResponseHandler(Supplier<WebResourceResponse> supplier) { this.supplier = supplier; }

    @Override
    public boolean processRequest(CefRequest request, CefCallback callback) {
        CompletableFuture.supplyAsync(supplier).whenComplete((result, error) -> {
            response = result;
            if (error == null) callback.Continue();
            else callback.cancel();
        });
        return true;
    }

    @Override
    public void getResponseHeaders(CefResponse target, IntRef length, StringRef redirect) {
        String mimeType = response.getMimeType() == null ? "text/plain" : response.getMimeType();
        Map<String, String> headers = new HashMap<>();
        if (response.getResponseHeaders() != null) headers.putAll(response.getResponseHeaders());
        if (response.getEncoding() != null && headers.keySet().stream().noneMatch("content-type"::equalsIgnoreCase)) {
            headers.put("Content-Type", mimeType + "; charset=" + response.getEncoding());
        }
        target.setMimeType(mimeType);
        target.setStatus(response.getStatusCode());
        target.setStatusText(response.getReasonPhrase());
        target.setHeaderMap(headers);
        length.set(-1);
    }

    @Override
    public boolean readResponse(byte[] out, int size, IntRef read, CefCallback callback) {
        try {
            InputStream data = response.getData();
            int count = data == null ? -1 : data.read(out, 0, size);
            read.set(Math.max(count, 0));
            return count > 0;
        } catch (IOException e) {
            read.set(0);
            return false;
        }
    }
}
