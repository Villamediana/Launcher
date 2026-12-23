package com.aura.launcher.ai

import android.content.res.Resources
import com.aura.launcher.R

/** What went wrong, in the person's language when it is one of the usual things; the error itself otherwise. */
fun Throwable.inWords(res: Resources): String = when {
    this !is FoundryError -> message ?: javaClass.simpleName
    offline -> res.getString(R.string.assist_offline)
    status == 401 || status == 403 -> res.getString(R.string.assist_bad_key)
    status == 429 -> res.getString(R.string.assist_busy)
    else -> message ?: javaClass.simpleName
}
