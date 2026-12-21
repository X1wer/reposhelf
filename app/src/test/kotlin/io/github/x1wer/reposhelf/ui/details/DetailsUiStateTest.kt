// SPDX-FileCopyrightText: 2026 RepoShelf contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.x1wer.reposhelf.ui.details

import io.github.x1wer.reposhelf.core.apk.InstalledAppInfo
import io.github.x1wer.reposhelf.core.model.Release
import io.github.x1wer.reposhelf.core.update.VersionVerdict
import org.junit.Test
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** A fő gomb döntése (D-153): telepítés, frissítés vagy megnyitás. */
class DetailsUiStateTest {

    private fun release(tag: String) = Release(
        id = 1, tagName = tag, name = null, isPrerelease = false, isDraft = false,
        createdAt = Instant.EPOCH, publishedAt = Instant.EPOCH, body = null, htmlUrl = null, isImmutable = null, assets = emptyList(),
    )

    private fun installed(versionName: String?) = InstalledAppInfo("hu.example.app", versionCode = 3, versionName = versionName, signingHistory = emptyList())

    @Test
    fun verdict_followsTheInstalledVersion() {
        assertEquals(VersionVerdict.NOT_INSTALLED, DetailsUiState(release = release("v1.2.0")).versionVerdict)
        assertEquals(VersionVerdict.NEWER, DetailsUiState(release = release("v1.2.0"), installed = installed("1.1.0")).versionVerdict)
        assertEquals(VersionVerdict.SAME, DetailsUiState(release = release("v1.2.0"), installed = installed("1.2.0")).versionVerdict)
        assertEquals(VersionVerdict.UNKNOWN, DetailsUiState(release = release("nightly"), installed = installed("build-7")).versionVerdict)
        assertEquals(VersionVerdict.UNKNOWN, DetailsUiState(installed = installed("1.0")).versionVerdict)
    }

    @Test
    fun withoutARelease_installCannotStart() {
        assertFalse(DetailsUiState().canStartInstall)
        assertFalse(DetailsUiState(release = release("v1.0.0")).canStartInstall)
    }
}
