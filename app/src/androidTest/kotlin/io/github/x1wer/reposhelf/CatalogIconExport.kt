// SPDX-FileCopyrightText: 2026 RepoShelf contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.x1wer.reposhelf

import android.graphics.Bitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Karbantartói segéd a katalógus ikonjaihoz (D-153), nem teszt: a készüléken telepített alkalmazások ikonját úgy menti
 * PNG-be, ahogy az Android megjeleníti (adaptív ikonnál a rendszer maszkjával). Csak kifejezett kérésre fut:
 *
 *     adb shell am instrument -w -e class io.github.x1wer.reposhelf.CatalogIconExport \
 *         -e exportIcons csomag1,csomag2 [-e iconSize 256] io.github.x1wer.reposhelf.test/androidx.test.runner.AndroidJUnitRunner
 *     adb pull /sdcard/Android/data/io.github.x1wer.reposhelf/files/catalog-icons
 *
 * Az eredmény a katalógusrepó `icons/<id>.png` fájlja lehet (a katalógus eszközei ellenőrzik).
 */
@RunWith(AndroidJUnit4::class)
class CatalogIconExport {

    @Test
    fun exportRequestedIcons() {
        val arguments = InstrumentationRegistry.getArguments()
        val packages = arguments.getString("exportIcons")
        assumeTrue("csak kézi futtatásra: -e exportIcons csomag1,csomag2", !packages.isNullOrBlank())
        val size = arguments.getString("iconSize")?.toIntOrNull()?.coerceIn(48, 512) ?: 256
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val out = File(checkNotNull(context.getExternalFilesDir(null)), "catalog-icons").apply { mkdirs() }
        packages!!.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { packageName ->
            val bitmap = context.packageManager.getApplicationIcon(packageName).toBitmap(size, size, Bitmap.Config.ARGB_8888)
            File(out, "$packageName.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
    }
}
