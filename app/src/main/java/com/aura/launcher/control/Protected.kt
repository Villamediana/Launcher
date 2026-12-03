package com.aura.launcher.control

import android.content.Context

/**
 * Apps the screen agent never reads or touches: banks and payment apps.
 *
 * A bank screen is the last place for an assistant's hands, and these apps
 * also refuse to run while an accessibility service is on.
 */
object Protected {
    /** Distinctive enough to match anywhere in the package name. */
    private val NAMES = listOf(
        "nubank", "santander", "itau", "bradesco", "bancodobrasil", "caixa", "gabba", "bancointer",
        "intermedium", "c6bank", "banrisul", "sicredi", "sicoob", "willbank", "bancopan", "agibank",
        "bancobmg", "daycoval", "banestes", "nuinvest", "toroinvestimentos", "bankofamerica",
        "picpay", "mercadopago", "pagseguro", "pagbank", "recargapay", "infinitepay", "cloudwalk",
        "paypal", "transferwise", "revolut", "binance", "meugovbr",
    )

    /** Short names, matched only as a whole part of the package ("com.nu.production"). */
    private val PARTS = setOf(
        "nu", "bb", "inter", "neon", "btg", "xp", "xpi", "rico", "clear", "digio", "sofisa", "safra",
        "original", "wise", "bbva", "hsbc", "citi", "chase", "bs2", "brb", "banese", "nomad",
        "stone", "cielo", "getnet", "sumup", "ame", "mercantil",
    )

    fun isProtected(context: Context, packageName: String): Boolean {
        val p = packageName.lowercase()
        if (p.isEmpty() || p == context.packageName) return false
        // Government apps (gov.br, Caixa Tem, FGTS) check for the same thing.
        if (p.startsWith("br.gov.")) return true
        return NAMES.any { it in p } || p.split('.').any { it in PARTS }
    }
}
