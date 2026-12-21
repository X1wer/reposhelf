// SPDX-FileCopyrightText: 2026 RepoShelf contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.x1wer.reposhelf.core.data.catalog

import io.github.x1wer.reposhelf.core.model.CatalogApp
import io.github.x1wer.reposhelf.core.model.CatalogCategory
import io.github.x1wer.reposhelf.core.model.ProviderId
import io.github.x1wer.reposhelf.core.model.ProviderRepoId
import io.github.x1wer.reposhelf.core.model.RepoRef
import org.junit.Test
import kotlin.test.assertEquals

/** A katalógusbejegyzés tárolása és visszaolvasása minden mezővel, az ikon kivonatával együtt (D-153). */
class CatalogEntityMappingTest {

    private fun app(iconSha256: String?) = CatalogApp(
        id = "headphone-alarm",
        name = "Headphone Alarm",
        repo = RepoRef(ProviderId.GITHUB, "X1wer", "HeadphoneAlarm"),
        repositoryId = ProviderRepoId(1450285535),
        packageName = "hu.ulpifex.fulesebreszto",
        signingCertSha256 = listOf("7".repeat(64)),
        minVersionCode = null,
        keywords = listOf("alarm", "ébresztő"),
        category = CatalogCategory.UTILITIES,
        assetFilter = null,
        iconSha256 = iconSha256,
    )

    @Test
    fun roundTrip_keepsEveryField_includingTheIconHash() {
        val withIcon = app("a".repeat(64))
        assertEquals(withIcon, withIcon.toEntity().toModelOrNull())
        val withoutIcon = app(null)
        assertEquals(withoutIcon, withoutIcon.toEntity().toModelOrNull())
    }
}
