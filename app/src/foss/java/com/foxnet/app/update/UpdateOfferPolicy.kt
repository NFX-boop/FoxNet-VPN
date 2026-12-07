package com.foxnet.app.update

/** Skip only the exact offered build; manual actions never consult this policy. */
internal object UpdateOfferPolicy {
    fun show(candidateCode: Long, skippedCode: Long): Boolean =
        skippedCode <= 0L || candidateCode != skippedCode
}
