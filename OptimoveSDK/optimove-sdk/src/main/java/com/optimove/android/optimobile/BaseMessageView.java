package com.optimove.android.optimobile;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.Pair;
import android.view.Display;
import android.view.DisplayCutout;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.SslErrorHandler;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ProgressBar;
import android.widget.RelativeLayout;

import androidx.annotation.AnyThread;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.annotation.UiThread;

import com.optimove.android.BuildConfig;
import com.optimove.android.R;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

abstract class BaseMessageView extends WebViewClient {

    protected enum MessageCloseSource {
        HARDWARE,
        CLIENT
    }

    private enum State {
        INITIAL,
        LOADING,
        READY,
        DISPOSED
    }
    private static final String TAG = BaseMessageView.class.getName();

    private static final String HOST_MESSAGE_TYPE_PRESENT_MESSAGE = "PRESENT_MESSAGE";
    private static final String HOST_MESSAGE_TYPE_CLOSE_MESSAGE = "CLOSE_MESSAGE";
    private static final String HOST_MESSAGE_TYPE_SET_NOTCH_INSETS = "SET_NOTCH_INSETS";

    private static final String JS_NAME = "Android";

    private State state;
    private boolean pageFinished;

    @NonNull
    protected final Activity currentActivity;

    @Nullable
    private WebView wv;
    @Nullable
    private Dialog dialog;
    @Nullable
    private ProgressBar spinner;

    private boolean hidden = false;

    private int prevStatusBarColor;
    private boolean prevFlagTranslucentStatus;
    private boolean prevFlagDrawsSystemBarBackgrounds;
    private final boolean manageStatusBarColor;


    @UiThread
    BaseMessageView(@NonNull Activity currentActivity, boolean manageStatusBarColor) {
        this.state = State.INITIAL;
        pageFinished = false;

        this.currentActivity = currentActivity;
        this.manageStatusBarColor = manageStatusBarColor;
    }

    @UiThread
    void dispose() {
        if (state == State.DISPOSED) return;
        closeDialog(currentActivity);
        state = State.DISPOSED;
    }

    @UiThread
    void setHidden(boolean hidden) {
        if (this.hidden == hidden) return;
        this.hidden = hidden;
        applyVisibility();
    }

    @UiThread
    private void applyVisibility() {
        if (dialog == null) {
            return;
        }

        Window window = dialog.getWindow();
        if (window != null) {
            int inputFlags = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            if (hidden) {
                window.addFlags(inputFlags);
            } else {
                window.clearFlags(inputFlags);
            }
        }

        if (hidden) {
            dialog.hide();
        } else {
            dialog.show();
        }
    }

    @UiThread
    void handleViewError(){
        if (state == State.DISPOSED) return;
        dispose();

        onViewError();
    }

    @UiThread
    protected void sendCurrentMessageToClient() {
        if (state == State.READY && pageFinished) {
            JSONObject content = this.getCurrentMessageContent();

            sendToClient(HOST_MESSAGE_TYPE_PRESENT_MESSAGE, content);
        }
    }

    @UiThread
    private void setSpinnerVisibility(int visibility) {
        if (spinner != null) {
            spinner.setVisibility(visibility);
        }
    }

    @UiThread
    protected void sendToClient(String type, JSONObject data) {
        if (wv == null) {
            return;
        }

        JSONObject j = new JSONObject();
        try {
            j.put("data", data);
            j.put("type", type);
        } catch (JSONException e) {
            Log.d(TAG, "Could not create client message");
            return;
        }

        String script = "window.postHostMessage(" + j.toString() + ")";

        wv.evaluateJavascript(script, null);
    }

    @UiThread
    private void setStatusBarColorForDialog(Activity currentActivity) {
        if (currentActivity == null) {
            return;
        }

        Window window = currentActivity.getWindow();

        prevStatusBarColor = window.getStatusBarColor();

        int flags = window.getAttributes().flags;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            prevFlagTranslucentStatus = (flags & WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS) != 0;
            window.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS);
        }

        prevFlagDrawsSystemBarBackgrounds = (flags & WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS) != 0;
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        int statusBarColor;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            statusBarColor = currentActivity.getResources().getColor(R.color.statusBarColorForNotch, null);
        } else {
            statusBarColor = currentActivity.getResources().getColor(R.color.statusBarColorForNotch);
        }

        window.setStatusBarColor(statusBarColor);
    }

    @UiThread
    private void unsetStatusBarColorForDialog(Activity dialogActivity) {
        if (dialogActivity == null) {
            return;
        }

        Window window = dialogActivity.getWindow();
        window.setStatusBarColor(prevStatusBarColor);

        if (prevFlagTranslucentStatus) {
            window.addFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS);
        }

        if (!prevFlagDrawsSystemBarBackgrounds) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        }
    }

    @UiThread
    private void closeDialog(Activity dialogActivity) {
        if (dialog != null) {
            dialog.setOnKeyListener(null);
            dialog.dismiss();

            if (manageStatusBarColor) {
                unsetStatusBarColorForDialog(dialogActivity);
            }
        }

        if (null != wv) {
            wv.destroy();
        }

        dialog = null;
        wv = null;
        spinner = null;
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface", "InflateParams"})
    @UiThread
    protected void showWebView(@NonNull final Activity currentActivity, @NonNull String iarUrl) {
        try {
            if (BuildConfig.DEBUG) {
                WebView.setWebContentsDebuggingEnabled(true);
            }

            RelativeLayout.LayoutParams paramsWebView = new RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT);
            dialog = new Dialog(currentActivity, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);

            Window window = dialog.getWindow();
            if (window != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                WindowManager.LayoutParams windowAttributes = dialog.getWindow().getAttributes();
                windowAttributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;

                View view = window.getDecorView();
                view.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
            }

            LayoutInflater inflater = (LayoutInflater) currentActivity.getSystemService(Context.LAYOUT_INFLATER_SERVICE);
            dialog.setContentView(inflater.inflate(R.layout.optimobile_dialog_view, null), paramsWebView);
            dialog.setOnKeyListener((dialog, keyCode, event) -> {
                if (keyCode == KeyEvent.KEYCODE_BACK && event.getAction() != KeyEvent.ACTION_DOWN) {
                    closeCurrentMessage(MessageCloseSource.HARDWARE);
                }
                return true;
            });

            wv = dialog.findViewById(R.id.optimobile_webview);
            spinner = dialog.findViewById(R.id.optimobile_progressBar);

            if (null == wv || null == spinner) {
                dispose();
                return;
            }

            int cacheMode = WebSettings.LOAD_DEFAULT;
            if (BuildConfig.DEBUG) {
                cacheMode = WebSettings.LOAD_NO_CACHE;
            }
            wv.getSettings().setCacheMode(cacheMode);

            wv.setBackgroundColor(android.graphics.Color.TRANSPARENT);

            WebSettings settings = wv.getSettings();
            settings.setJavaScriptEnabled(true);
            settings.setAllowFileAccess(false);
            settings.setAllowContentAccess(false);

            settings.setMediaPlaybackRequiresUserGesture(false);


            wv.addJavascriptInterface(this, JS_NAME);
            wv.setWebViewClient(this);

            dialog.show();
            applyVisibility();
            setSpinnerVisibility(View.VISIBLE);
            wv.loadUrl(iarUrl);
            state = State.LOADING;
        } catch (Exception e) {
            Optimobile.log(TAG, e.getMessage());
        }
    }

    protected void closeCurrentMessage(MessageCloseSource source) {
        sendToClient(HOST_MESSAGE_TYPE_CLOSE_MESSAGE, null);

        onMessageCloseRequested(source);
    }

    @Override
    public void onPageFinished(WebView view, String url) {
        view.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        if (manageStatusBarColor) {
            setStatusBarColorForDialog(currentActivity);
        }
        pageFinished = true;

        sendCurrentMessageToClient();

        super.onPageFinished(view, url);
    }

    @Override
    public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse errorResponse) {
        super.onReceivedHttpError(view, request, errorResponse);

        String url = request.getUrl().toString();

        try {
            // Only consider handling for failures of our renderer assets
            // 3rd-party fonts/images etc. shouldn't trigger this
            String iarBaseUrl = Optimobile.urlForService(UrlBuilder.Service.IAR, "");
            if (!url.startsWith(iarBaseUrl)) {
                return;
            }

            // Cached index page may refer to stale JS/CSS file hashes
            // Evict the cache to allow next presentation to re-fetch
            if (404 == errorResponse.getStatusCode()) {
                view.clearCache(true);
            }

            handleViewError();
        } catch (Optimobile.PartialInitialisationException e) {
            Optimobile.log(TAG, "Cannot handle HTTP error: credentials not yet available");
        }
    }

    @Override
    public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
        handler.cancel();

        // The main frame is the renderer page, so it is under the renderer's address and still closes.
        if (!shouldCloseOnLoadError(false, error.getUrl())) {
            Optimobile.log(TAG, "Content resource SSL error ignored: " + error.getPrimaryError() + " " + error.getUrl());
            return;
        }

        handleViewError();
    }

    @Override
    public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
        handleViewError();

        // Allow app to keep running, don't terminate
        return true;
    }

    @Override
    public void onReceivedError(WebView view, int errorCode, String description, String failingUrl) {
        Optimobile.log(TAG, "Error code: " + errorCode + ". " + description + " " + failingUrl);

        String extension = failingUrl.substring(failingUrl.length() - 4);
        boolean isVideo = extension.matches(".mp4|.m4a|.m4p|.m4b|.m4r|.m4v");
        if (errorCode == -1 && "net::ERR_FAILED".equals(description) && isVideo) {
            // This is a workaround for a bug in the WebView.
            // See these chromium issues for more context:
            // https://bugs.chromium.org/p/chromium/issues/detail?id=1023678
            // https://bugs.chromium.org/p/chromium/issues/detail?id=1050635

            //We encountered the issue only with some (and not other) videos, but possibly not limited to other file types
            return;
        }

        handleViewError();
    }

    @Override
    @RequiresApi(Build.VERSION_CODES.M)
    public void onReceivedError(WebView view, WebResourceRequest req, WebResourceError rerr) {
        String url = req.getUrl().toString();

        // Called for every resource the page loads. A failed image, font etc. leaves the message on screen with that
        // piece missing; only the renderer itself failing to load closes it.
        if (!shouldCloseOnLoadError(req.isForMainFrame(), url)) {
            Optimobile.log(TAG, "Content resource error ignored: " + rerr.getErrorCode() + ". " + rerr.getDescription() + " " + url);
            return;
        }

        onReceivedError(view, rerr.getErrorCode(), rerr.getDescription().toString(), url);
    }

    // Main frame alone is not enough: the renderer's own JS/CSS load as sub-resources from the IAR host. If one of
    // them fails, the page loads but the renderer never starts, and with no load timeout an empty dialog would stay.
    private boolean shouldCloseOnLoadError(boolean isMainFrame, @Nullable String url) {
        if (isMainFrame) {
            return true;
        }

        try {
            String iarBaseUrl = Optimobile.urlForService(UrlBuilder.Service.IAR, "");
            return url == null || url.startsWith(iarBaseUrl);
        } catch (Optimobile.PartialInitialisationException e) {
            // Renderer address unknown: keep the old behaviour and close
            return true;
        }
    }

    @JavascriptInterface
    @AnyThread
    public void postClientMessage(String msg) {
        String messageType;
        JSONObject data;
        try {
            JSONObject message = new JSONObject(msg);
            messageType = message.getString("type");
            data = message.optJSONObject("data");
        } catch (JSONException e) {
            Log.d(TAG, "Incorrect message format: " + msg);
            return;
        }

        switch (messageType) {
            case "READY":
                currentActivity.runOnUiThread(() -> {
                    if (state == State.DISPOSED) {
                        return;
                    }

                    state = State.READY;

                    maybeSetNotchInsets(currentActivity);
                    sendCurrentMessageToClient();
                });
                return;
            case "MESSAGE_OPENED":
                currentActivity.runOnUiThread(() -> {
                    if (state == State.DISPOSED) {
                        return;
                    }

                    setSpinnerVisibility(View.GONE);
                    onMessageOpened();
                });
                return;
            case "MESSAGE_CLOSED":
                currentActivity.runOnUiThread(() -> {
                    if (state == State.DISPOSED) {
                        return;
                    }

                    onMessageClosedByClient();
                });
                return;
            case "EXECUTE_ACTIONS":
                onExecuteActions(data);
                return;
            case "COMMAND":
                onCommand(data);
                return;
            case "PRESENTATION_ERROR":
                currentActivity.runOnUiThread(this::handleViewError);
                return;
            default:
                Log.d(TAG, "Unknown message type: " + messageType);
        }
    }


        @UiThread
    private void maybeSetNotchInsets(Context context) {
        if (dialog == null) {
            return;
        }

        Window window = dialog.getWindow();
        if (window == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return;
        }

        WindowInsets insets = window.getDecorView().getRootWindowInsets();
        if (insets == null) {
            return;
        }

        DisplayCutout displayCutout = insets.getDisplayCutout();
        if (displayCutout == null) {
            return;
        }

        List<Rect> cutoutBoundingRectangles = displayCutout.getBoundingRects();
        if (cutoutBoundingRectangles.isEmpty()) {
            return;
        }

        Pair<Boolean, Boolean> notchPositions = determineNotchPositions(window, cutoutBoundingRectangles);
        float density = context.getResources().getDisplayMetrics().density;

        JSONObject notchData = new JSONObject();
        try {
            notchData.put("hasNotchOnTheLeft", notchPositions.first);
            notchData.put("hasNotchOnTheRight", notchPositions.second);
            notchData.put("insetTop", displayCutout.getSafeInsetTop() / density);
            notchData.put("insetRight", displayCutout.getSafeInsetRight() / density);
            notchData.put("insetBottom", displayCutout.getSafeInsetBottom() / density);
            notchData.put("insetLeft", displayCutout.getSafeInsetLeft() / density);

            sendToClient(HOST_MESSAGE_TYPE_SET_NOTCH_INSETS, notchData);
        } catch (JSONException e) {
            Optimobile.log(TAG, e.getMessage());
        }
    }

    @UiThread
    private Pair<Boolean, Boolean> determineNotchPositions(Window window, List<Rect> cutoutBoundingRectangles) {
        Display display = window.getWindowManager().getDefaultDisplay();
        DisplayMetrics outMetrics = new DisplayMetrics();
        display.getMetrics(outMetrics);

        boolean hasNotchOnTheRight = false;
        boolean hasNotchOnTheLeft = false;
        for (Rect rect : cutoutBoundingRectangles) {
            if (rect.top == 0) {
                if (rect.left > outMetrics.widthPixels - rect.right) {
                    hasNotchOnTheRight = true;
                } else if (rect.left < outMetrics.widthPixels - rect.right) {
                    hasNotchOnTheLeft = true;
                }
            } else if (rect.right >= outMetrics.widthPixels) {
                hasNotchOnTheRight = true;
            } else if (rect.left == 0) {
                hasNotchOnTheLeft = true;
            }
        }

        return new Pair<>(hasNotchOnTheLeft, hasNotchOnTheRight);
    }

    // - Abstracts
    abstract protected JSONObject getCurrentMessageContent();

    abstract protected void onMessageClosedByClient();

    abstract protected void onMessageCloseRequested(MessageCloseSource source);

    abstract protected void onMessageOpened();

    abstract protected void onExecuteActions(JSONObject data);

    abstract protected void onCommand(JSONObject data);

    @UiThread
    abstract protected void onViewError();
}
