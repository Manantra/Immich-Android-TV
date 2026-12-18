package nl.giejay.android.tv.immich.auth

import androidx.annotation.StringRes
import nl.giejay.android.tv.immich.R
import nl.giejay.android.tv.immich.api.ImmichHttpsPolicy

@StringRes
internal fun amazonSignInInputError(server: String, key: String): Int? = when {
    server.isBlank() -> R.string.enter_server_url
    ImmichHttpsPolicy.validatedServer(server) == null -> R.string.enter_valid_server_url
    key.isBlank() -> R.string.amazon_enter_api_key
    !ImmichHttpsPolicy.validKey(key) -> R.string.amazon_invalid_api_key
    else -> null
}
