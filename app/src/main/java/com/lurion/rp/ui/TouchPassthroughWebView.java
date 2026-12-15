package com.lurion.rp.ui;

import android.content.Context;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.webkit.JavascriptInterface;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * WebView de overlay transparente sobre o jogo.
 *
 * O "pointer-events:none" do CSS NÃO impede a WebView do Android de consumir o
 * toque: um overlay em tela cheia "engole" TODOS os eventos e o jogo para de
 * responder (não dá para andar, girar a câmera nem usar os controles nativos).
 *
 * Esta subclasse só deixa a WebView consumir um toque quando ele cai sobre um
 * elemento realmente interativo. O HTML informa esses retângulos (em CSS px)
 * chamando:
 *
 *   window.Passthrough.setHitAreas('{"w":innerWidth,"h":innerHeight,"rects":[[x,y,w,h],...]}')
 */
public class TouchPassthroughWebView extends android.webkit.WebView {

    private final List<RectF> mHitAreas = new ArrayList<>(); // em pixels da view
    private boolean mGestureOnUi = false;

    public TouchPassthroughWebView(Context context) {
        super(context);
    }

    /** Define as áreas interativas — chamado pelo JS (reportAreas). */
    @JavascriptInterface
    public void setHitAreas(String json) {
        try {
            JSONObject o = new JSONObject(json);
            float innerW = (float) o.optDouble("w", 0);
            float innerH = (float) o.optDouble("h", 0);
            JSONArray rects = o.optJSONArray("rects");

            List<RectF> areas = new ArrayList<>();
            int vw = getWidth();
            int vh = getHeight();
            if (rects != null && innerW > 0 && innerH > 0 && vw > 0 && vh > 0) {
                float sx = vw / innerW; // CSS px -> pixels da view
                float sy = vh / innerH;
                for (int i = 0; i < rects.length(); i++) {
                    JSONArray r = rects.optJSONArray(i);
                    if (r == null || r.length() < 4) continue;
                    float x = (float) r.optDouble(0);
                    float y = (float) r.optDouble(1);
                    float w = (float) r.optDouble(2);
                    float h = (float) r.optDouble(3);
                    areas.add(new RectF(x * sx, y * sy, (x + w) * sx, (y + h) * sy));
                }
            }
            synchronized (mHitAreas) {
                mHitAreas.clear();
                mHitAreas.addAll(areas);
            }
        } catch (Exception ignored) {
        }
    }

    private boolean isOnInteractiveArea(float x, float y) {
        synchronized (mHitAreas) {
            for (int i = 0; i < mHitAreas.size(); i++) {
                if (mHitAreas.get(i).contains(x, y)) return true;
            }
        }
        return false;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        // Ao (re)dimensionalizar, as áreas mudaram de escala — pede ao HTML
        // para reportá-las novamente.
        try {
            evaluateJavascript("if(typeof reportAreas==='function'){reportAreas();}", null);
        } catch (Exception ignored) {
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                // Decide UMA vez por gesto: só captura se o toque começou na UI.
                mGestureOnUi = isOnInteractiveArea(e.getX(), e.getY());
                return mGestureOnUi && super.onTouchEvent(e);
            case MotionEvent.ACTION_MOVE:
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_POINTER_UP:
                return mGestureOnUi && super.onTouchEvent(e);
            default:
                // Fora de qualquer área interativa -> deixa o toque passar para
                // o jogo (SurfaceView) por baixo.
                return false;
        }
    }
}
