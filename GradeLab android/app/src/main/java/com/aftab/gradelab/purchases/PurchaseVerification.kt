package com.aftab.gradelab.purchases

import android.util.Base64
import com.android.billingclient.api.Purchase
import org.json.JSONObject
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

/** Public licensing key from this app's Google Play Console. This is intentionally shipped in the app. */
private const val PlayPublicKey = "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAoEdb85OAgdwHbqlhEcm7WzR4gEThL9XOnHz+rCMeSTH2cRKHAT4XJVQBEEBqvy0hEY1swqkODmXv0c03Am04XvcM561VYKFKbgXMrKSFD8TphxcP95NeVpoRNHrmdeSfznYfSHKEEBykhra1vqoA4bgyizEMe3OrIRAZPJ3DUxiRiiMZX8SCNO74lpJYYhvdq+HYzBcT0hHGojQxRndJ9LjCWuVLDRsomtLH7iCoTqP2gfyyfWGWqYGBTjniOiq5y2gwjYnsF2pQLa+fhXctH39NmYEN2T8qkoDpfdJrOHWXXJ/+fjSD1J80mvDHxkAsHwb1Vw8szyJ2LD8WnhpP1QIDAQAB"

internal fun verifiedPurchase(purchase: Purchase, packageName: String): Boolean = runCatching {
    if (purchase.purchaseToken.isBlank() || JSONObject(purchase.originalJson).optString("packageName") != packageName) return false
    val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.decode(PlayPublicKey, Base64.DEFAULT)))
    Signature.getInstance("SHA1withRSA").run {
        initVerify(key)
        update(purchase.originalJson.toByteArray(Charsets.UTF_8))
        verify(Base64.decode(purchase.signature, Base64.DEFAULT))
    }
}.getOrDefault(false)
