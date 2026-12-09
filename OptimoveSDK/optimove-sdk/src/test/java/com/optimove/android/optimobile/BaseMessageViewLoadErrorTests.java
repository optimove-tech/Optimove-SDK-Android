package com.optimove.android.optimobile;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.app.Activity;
import android.net.Uri;
import android.net.http.SslError;
import android.webkit.SslErrorHandler;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * AB#308529 (customer case AB#308266): a failed resource inside a message (image, font, ...) must not close the message;
 * only the renderer itself (its page or its own files) failing to load does.
 */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE)
public class BaseMessageViewLoadErrorTests {

    private static final String RENDERER_BASE_URL = "https://iar.app.delivery";
    private static final String BROKEN_IMAGE_URL = "https://i-uk-1.app.delivery/384.0000305175781x/";
    private static final String THIRD_PARTY_URL = "https://fonts.example.com/font.woff2";
    private static final String RENDERER_SCRIPT_URL = RENDERER_BASE_URL + "/static/js/bundle.abc123.js";

    private static final int ERROR_UNKNOWN = -1;
    private static final String ORB_BLOCKED = "net::ERR_BLOCKED_BY_ORB";

    private UrlBuilder previousUrlBuilder;
    private TestMessageView messageView;
    private WebView webView;

    @Before
    public void setUp() {
        previousUrlBuilder = Optimobile.urlBuilder;
        Optimobile.urlBuilder = new UrlBuilder(UrlBuilder.defaultMapping("uk-1"));
        messageView = new TestMessageView(mock(Activity.class));
        webView = mock(WebView.class);
    }

    @After
    public void tearDown() {
        Optimobile.urlBuilder = previousUrlBuilder;
    }

    @Test
    public void ab_308529_ac_1_contentResourceFailureDoesNotClose() {
        messageView.onReceivedError(webView, request(BROKEN_IMAGE_URL, false), error(ERROR_UNKNOWN, ORB_BLOCKED));
        messageView.onReceivedError(webView, request(THIRD_PARTY_URL, false), error(-2, "net::ERR_NAME_NOT_RESOLVED"));

        Assert.assertEquals("a failed content resource must not close the message", 0, messageView.viewErrors);
    }

    @Test
    public void ab_308529_ac_2_contentResourceSslErrorDoesNotClose() {
        SslErrorHandler handler = mock(SslErrorHandler.class);

        messageView.onReceivedSslError(webView, handler, sslError(BROKEN_IMAGE_URL));

        verify(handler).cancel();
        Assert.assertEquals("a certificate error on a content resource must not close the message", 0, messageView.viewErrors);
    }

    @Test
    public void ab_308529_ac_3_mainFrameFailureCloses() {
        // A host outside the renderer's address, so only the main-frame rule can close it (e.g. after a redirect)
        messageView.onReceivedError(webView, request("https://other.example/", true), error(-6, "net::ERR_CONNECTION_REFUSED"));

        Assert.assertEquals(1, messageView.viewErrors);
    }

    @Test
    public void ab_308529_ac_4_rendererResourceFailureCloses() {
        messageView.onReceivedError(webView, request(RENDERER_SCRIPT_URL, false), error(-2, "net::ERR_NAME_NOT_RESOLVED"));

        Assert.assertEquals(1, messageView.viewErrors);
    }

    @Test
    public void ab_308529_ac_4_rendererResourceSslErrorCloses() {
        SslErrorHandler handler = mock(SslErrorHandler.class);

        messageView.onReceivedSslError(webView, handler, sslError(RENDERER_SCRIPT_URL));

        verify(handler).cancel();
        Assert.assertEquals(1, messageView.viewErrors);
    }

    @Test
    public void ab_308529_ac_5_unknownRendererAddressCloses() {
        Optimobile.urlBuilder = null;

        messageView.onReceivedError(webView, request(BROKEN_IMAGE_URL, false), error(ERROR_UNKNOWN, ORB_BLOCKED));

        Assert.assertEquals(1, messageView.viewErrors);
    }

    @Test
    public void ab_308529_ac_5_unknownRendererAddressSslErrorCloses() {
        Optimobile.urlBuilder = null;
        SslErrorHandler handler = mock(SslErrorHandler.class);

        messageView.onReceivedSslError(webView, handler, sslError(BROKEN_IMAGE_URL));

        verify(handler).cancel();
        Assert.assertEquals(1, messageView.viewErrors);
    }

    private static WebResourceRequest request(String url, boolean isMainFrame) {
        WebResourceRequest request = mock(WebResourceRequest.class);
        when(request.getUrl()).thenReturn(Uri.parse(url));
        when(request.isForMainFrame()).thenReturn(isMainFrame);
        return request;
    }

    private static WebResourceError error(int code, String description) {
        WebResourceError error = mock(WebResourceError.class);
        when(error.getErrorCode()).thenReturn(code);
        when(error.getDescription()).thenReturn(description);
        return error;
    }

    private static SslError sslError(String url) {
        SslError error = mock(SslError.class);
        when(error.getUrl()).thenReturn(url);
        return error;
    }

    private static class TestMessageView extends BaseMessageView {
        int viewErrors;

        TestMessageView(Activity activity) {
            super(activity, false);
        }

        @Override
        protected JSONObject getCurrentMessageContent() {
            return null;
        }

        @Override
        protected void onMessageClosedByClient() {
        }

        @Override
        protected void onMessageCloseRequested(MessageCloseSource source) {
        }

        @Override
        protected void onMessageOpened() {
        }

        @Override
        protected void onExecuteActions(JSONObject data) {
        }

        @Override
        protected void onCommand(JSONObject data) {
        }

        @Override
        protected void onViewError() {
            viewErrors++;
        }
    }
}
