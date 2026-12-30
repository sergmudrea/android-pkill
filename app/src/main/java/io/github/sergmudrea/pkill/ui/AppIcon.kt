package io.github.sergmudrea.pkill.ui

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** App icons are small; ~150 of them fit easily. Missing ones are remembered too, so they are not looked up again. */
private object IconCache {
    private val cache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val missing = HashSet<String>()

    fun get(ctx: Context, pkg: String, px: Int): Bitmap? {
        cache.get(pkg)?.let { return it }
        if (pkg in missing) return null
        val bmp = runCatching { ctx.packageManager.getApplicationIcon(pkg).toBitmap(px, px) }.getOrNull()
        if (bmp == null) synchronized(missing) { missing += pkg } else cache.put(pkg, bmp)
        return bmp
    }
}

/**
 * The app's own icon, or a letter for system programs without one.
 * [grey] draws it in grey (frozen or disabled apps), like the launcher does.
 */
@Composable
fun AppIcon(pkg: String?, label: String, size: Dp = 40.dp, grey: Boolean = false) {
    val ctx = LocalContext.current
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { size.roundToPx() }
    val bmp by produceState<Bitmap?>(null, pkg) {
        value = if (pkg == null) null else withContext(Dispatchers.IO) { IconCache.get(ctx, pkg, px) }
    }
    val b = bmp
    if (b != null) {
        Image(
            bitmap = b.asImageBitmap(),
            contentDescription = null,
            modifier = Modifier.size(size).alpha(if (grey) 0.6f else 1f),
            colorFilter = if (grey) ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }) else null,
        )
    } else {
        Box(
            Modifier.size(size).clip(RoundedCornerShape(size / 4)).background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label.trim().firstOrNull()?.uppercase() ?: "?",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}
