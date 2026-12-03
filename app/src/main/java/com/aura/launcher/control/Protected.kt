package com.aura.launcher.control

import android.content.Context

/**
 * Apps the screen agent never reads or touches: banks and payment apps.
 *
 * A bank screen is the last place for an assistant's hands, and these apps
 * also refuse to run while an accessibility service is on.
 */
object Protected {
    private val HINTS = listOf(
        "nubank", "com.nu.", "santander", "itau", "bradesco", "bancodobrasil", "bb.android",
        "caixa", "bancointer", "c6bank", "picpay", "mercadopago", "banrisul", "sicredi",
        "sicoob", "safra", "original", "neon", "pagbank", "pagseguro", "willbank", "btg",
        "xpi", "nuinvest", "binance", "revolut", "paypal", "wise", "bbva",
    )

    fun isProtected(context: Context, packageName: String): Boolean {
        val p = packageName.lowercase()
        if (p.isEmpty() || p == context.packageName) return false
        return HINTS.any { it in p }
    }
}
