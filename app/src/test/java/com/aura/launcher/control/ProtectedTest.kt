package com.aura.launcher.control

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ProtectedTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun banksAndWalletsAreProtected() {
        listOf(
            "com.nu.production", "br.com.intermedium", "com.itau", "br.com.bb.android", "br.com.gabba.Caixa",
            "com.santander.app", "br.com.bradesco.next", "com.c6bank.app", "com.picpay", "com.mercadopago.wallet",
            "br.gov.caixa.tem", "br.gov.meugovbr", "co.stone.banking.mobile.flagship", "br.com.xp.carteira",
        ).forEach { assertTrue(it, Protected.isProtected(context, it)) }
    }

    @Test fun lookalikesAreNot() {
        listOf(
            "com.airbnb.android", "com.whatsapp", "com.google.android.youtube", "com.spotify.music",
            "com.moovit", "com.cleanmaster.mguard", "com.nuance.swype", "com.ricochet", "com.interactive.app",
        ).forEach { assertFalse(it, Protected.isProtected(context, it)) }
    }
}
