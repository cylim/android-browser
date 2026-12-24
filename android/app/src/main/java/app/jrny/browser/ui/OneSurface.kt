package app.jrny.browser.ui

import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.core.view.children
import org.mozilla.geckoview.GeckoView

/**
 * Keeps the engine on one drawing surface for as long as its TextureView keeps its texture.
 *
 * With [GeckoView.BACKEND_TEXTURE_VIEW], GeckoView 162 wraps its texture in a new `Surface` on
 * every frame the page draws (`onSurfaceTextureUpdated`) and hands it to the compositor as a new
 * surface. The compositor then starts over once a frame, and when the page stops drawing, the
 * last start can leave the page black until something on it changes: several seconds on a page
 * that has loaded (SPEC, "Browsing features"). A frame drawn into the same texture is not a new
 * surface, so that one call stays here; the texture's arrival, new size and end still reach the
 * engine. Call it after [GeckoView.setViewBackend].
 */
internal fun GeckoView.keepOneSurface() {
    val texture = children.filterIsInstance<TextureView>().firstOrNull() ?: return
    val engine = texture.surfaceTextureListener ?: return
    texture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) =
            engine.onSurfaceTextureAvailable(surface, width, height)

        override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) =
            engine.onSurfaceTextureSizeChanged(surface, width, height)

        override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean = engine.onSurfaceTextureDestroyed(surface)

        override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
    }
}
