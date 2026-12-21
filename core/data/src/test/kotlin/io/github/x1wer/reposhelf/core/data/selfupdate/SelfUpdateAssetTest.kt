// SPDX-FileCopyrightText: 2026 RepoShelf contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.x1wer.reposhelf.core.data.selfupdate

import io.github.x1wer.reposhelf.core.apk.AssetSelection
import io.github.x1wer.reposhelf.core.apk.AssetSelector
import io.github.x1wer.reposhelf.core.model.AssetFilterSyntax
import io.github.x1wer.reposhelf.core.model.ReleaseAsset
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/**
 * A saját kiadás állományának választása (D-155). A kiadásban az alap- és az F-Droid-változat APK-ja is ott van; a 0.2.0-ig
 * a saját frissítés szűrő nélkül választott, és a két jelölés nélküli APK között nem döntött („nincs telepíthető kiadás”).
 */
class SelfUpdateAssetTest {

    private val device = listOf("arm64-v8a", "armeabi-v7a", "armeabi")

    private fun release(vararg names: String) = names.mapIndexed { i, name ->
        ReleaseAsset(i.toLong(), name, null, null, 1000, "https://github.com/X1wer/reposhelf/releases/download/t/$name", null, "uploaded")
    }

    private val v020 = release("RepoShelf-v0.2.0-fdroid.apk", "RepoShelf-v0.2.0.apk", "SHA256SUMS", "THIRD_PARTY_NOTICES.md")
    private val v021 = release("RepoShelf-v0.2.1-fdroid.apk", "RepoShelf-v0.2.1-universal.apk", "SHA256SUMS", "THIRD_PARTY_NOTICES.md")

    @Test
    fun theFilterIsAllowedByTheRestrictedSyntax() {
        assertNull(AssetFilterSyntax.violation(SelfUpdateConfig.RELEASE_ASSET_FILTER))
    }

    @Test
    fun oldClientsWithoutAFilter_couldNotChooseFromTheOldNames_butPickTheUniversalApkFromTheNewOnes() {
        // Ez okozta a hibát a 0.1.0–0.2.0 telepítéseken.
        assertIs<AssetSelection.Ambiguous>(AssetSelector.select(v020, device, null))
        // A „-universal” név a régi kliensben is egyértelmű: a 0.2.1-re már frissülni tudnak.
        assertEquals("RepoShelf-v0.2.1-universal.apk", assertIs<AssetSelection.Single>(AssetSelector.select(v021, device, null)).asset.name)
    }

    @Test
    fun theNewFilter_picksTheStandardBuild_fromOldAndNewNames() {
        val filter = SelfUpdateConfig.RELEASE_ASSET_FILTER
        assertEquals("RepoShelf-v0.2.0.apk", assertIs<AssetSelection.Single>(AssetSelector.select(v020, device, filter)).asset.name)
        assertEquals("RepoShelf-v0.2.1-universal.apk", assertIs<AssetSelection.Single>(AssetSelector.select(v021, device, filter)).asset.name)
        // Az F-Droid-változat soha nem jöhet saját frissítésként.
        assertIs<AssetSelection.Ambiguous>(AssetSelector.select(release("RepoShelf-v0.3.0-fdroid.apk"), device, filter))
    }
}
