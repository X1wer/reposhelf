// SPDX-FileCopyrightText: 2026 RepoShelf contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.x1wer.reposhelf.ui.common

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.core.graphics.drawable.toBitmap
import io.github.x1wer.reposhelf.RepoShelfApplication
import io.github.x1wer.reposhelf.readAtMost
import io.github.x1wer.reposhelf.core.network.FetchRequest
import io.github.x1wer.reposhelf.core.network.FetchResponse
import io.github.x1wer.reposhelf.core.network.HttpFetcher
import io.github.x1wer.reposhelf.core.network.HttpPolicy
import io.github.x1wer.reposhelf.core.network.RetryPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Alkalmazásikonok a listákhoz és az adatlaphoz (D-153), ebben a sorrendben:
 * 1. telepített alkalmazásnál a rendszer saját ikonja (a PackageManagertől; hálózat nélkül, mindig a valódi);
 * 2. katalógusbeli alkalmazásnál a katalógus ikonja, ha van: a SHA-256-ja az ALÁÍRT katalógusban áll, ezért a képfájl
 *    csak egyező kivonattal kerül megjelenítésre (beépített példány az APK-ban, egyébként a katalógus mellől letöltve,
 *    méretkorláttal és helyi gyorsítótárral);
 * 3. egyébként a név kezdőbetűje (C. 6.2.).
 */
class AppIcons(
    context: Context,
    private val fetcher: HttpFetcher,
    /** A katalógus `catalog.json` címe: az ikonok mellette, az `icons/<id>.png` útvonalon vannak. */
    private val catalogUrl: HttpUrl,
) {
    private val appContext = context.applicationContext
    private val memory = LruCache<String, ImageBitmap>(MEMORY_ENTRIES)
    private val cacheDir = File(appContext.cacheDir, "catalog-icons")
    private val locks = ConcurrentHashMap<String, Mutex>()

    /** Ebben a futásban sikertelen letöltések: nem próbáljuk újra minden görgetésnél. */
    private val failed = ConcurrentHashMap.newKeySet<String>()

    suspend fun load(packageName: String?, catalogId: String?, iconSha256: String?, sizePx: Int): ImageBitmap? {
        if (packageName != null) installedIcon(packageName, sizePx)?.let { return it }
        if (catalogId == null || iconSha256 == null || !SHA256.matches(iconSha256)) return null
        return catalogIcon(catalogId, iconSha256, sizePx)
    }

    private suspend fun installedIcon(packageName: String, sizePx: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        val pm = appContext.packageManager
        val updated = try {
            pm.getPackageInfo(packageName, 0).lastUpdateTime
        } catch (_: PackageManager.NameNotFoundException) {
            return@withContext null
        }
        val key = "pkg:$packageName:$updated:$sizePx"
        memory.get(key)?.let { return@withContext it }
        val bitmap = try {
            pm.getApplicationIcon(packageName).toBitmap(sizePx, sizePx).asImageBitmap()
        } catch (_: PackageManager.NameNotFoundException) {
            return@withContext null
        } catch (_: RuntimeException) {
            return@withContext null
        }
        memory.put(key, bitmap)
        bitmap
    }

    private suspend fun catalogIcon(catalogId: String, sha256: String, sizePx: Int): ImageBitmap? {
        val key = "cat:$sha256:$sizePx"
        memory.get(key)?.let { return it }
        val file = locks.getOrPut(sha256) { Mutex() }.withLock { ensureFile(catalogId, sha256) } ?: return null
        val bitmap = withContext(Dispatchers.IO) { decode(file, sizePx) } ?: return null
        memory.put(key, bitmap)
        return bitmap
    }

    /** A kivonattal ellenőrzött képfájl a gyorsítótárban; beépített példányból vagy letöltésből. */
    private suspend fun ensureFile(catalogId: String, sha256: String): File? = withContext(Dispatchers.IO) {
        val target = File(cacheDir, "$sha256.png")
        if (target.isFile && sha256(target.readBytes()) == sha256) return@withContext target
        val bundled = try {
            appContext.assets.open("$BUNDLED_DIR/$catalogId.png").use { it.readAtMost(MAX_ICON_BYTES) }
        } catch (_: IOException) {
            null
        }
        val bytes = bundled?.takeIf { sha256(it) == sha256 } ?: download(catalogId, sha256) ?: return@withContext null
        try {
            cacheDir.mkdirs()
            val temp = File(cacheDir, "$sha256.tmp")
            temp.writeBytes(bytes)
            if (!temp.renameTo(target)) {
                temp.delete()
                return@withContext null
            }
            target
        } catch (_: IOException) {
            null
        }
    }

    private suspend fun download(catalogId: String, sha256: String): ByteArray? {
        if (sha256 in failed) return null
        val url = catalogUrl.resolve("icons/$catalogId.png") ?: return null
        val response = fetcher.get(FetchRequest(url, POLICY, retry = RetryPolicy.NONE))
        val body = (response as? FetchResponse.Success)?.body
        if (body == null || sha256(body) != sha256) {
            failed += sha256
            return null
        }
        return body
    }

    private fun decode(file: File, sizePx: Int): ImageBitmap? {
        // Csak méretellenőrzés után dekódolunk; a túl nagy képet elutasítjuk (a katalógus legfeljebb 512 px-t enged).
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outWidth > MAX_DIMENSION || bounds.outHeight > MAX_DIMENSION) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= sizePx && bounds.outHeight / (sample * 2) >= sizePx) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeFile(file.path, options)?.asImageBitmap()
    }

    companion object {
        /** Az APK-ba csomagolt ikonok (a beépített katalógus mellett). */
        const val BUNDLED_DIR = "catalog/icons"
        const val MAX_ICON_BYTES = 128 * 1024
        private const val MAX_DIMENSION = 1024
        private const val MEMORY_ENTRIES = 64
        private val SHA256 = Regex("[0-9a-f]{64}")
        private val POLICY = HttpPolicy.of("raw.githubusercontent.com", maxBodyBytes = MAX_ICON_BYTES.toLong())

        internal fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}

/**
 * Az alkalmazás ikonja (D-153): telepített ikon, katalógusikon vagy a név kezdőbetűje. Dekoratív: a név mindig külön
 * szövegként is szerepel, ezért nincs saját felolvasott leírása.
 */
@Composable
fun AppIcon(name: String, packageName: String?, catalogId: String?, iconSha256: String?, size: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val sizePx = with(LocalDensity.current) { size.roundToPx() }.coerceAtLeast(1)
    val icons = (context.applicationContext as RepoShelfApplication).container.appIcons
    val bitmap by produceState<ImageBitmap?>(null, packageName, catalogId, iconSha256, sizePx) {
        value = icons.load(packageName, catalogId, iconSha256, sizePx)
    }
    val image = bitmap
    if (image != null) {
        Image(image, contentDescription = null, modifier = modifier.size(size).clip(RoundedCornerShape(size / 5)))
    } else {
        LetterIcon(name, size, modifier)
    }
}

@Composable
private fun LetterIcon(name: String, size: Dp, modifier: Modifier) {
    Box(modifier.size(size).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
        // A betű a körhöz méretezett (nem a szövegméret-beállítás szerint), hogy ne lógjon ki belőle.
        val fontSize = with(LocalDensity.current) { (size * 0.45f).toSp() }
        Text(
            text = name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?",
            style = TextStyle(fontSize = fontSize, fontWeight = MaterialTheme.typography.titleMedium.fontWeight),
            color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
    }
}
