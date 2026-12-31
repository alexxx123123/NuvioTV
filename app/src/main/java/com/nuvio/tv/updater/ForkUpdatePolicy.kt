package com.nuvio.tv.updater

/** Fork updates must be a newer version of the same app, with the exact same signer. */
internal object ForkUpdatePolicy {
    fun accepts(
        installedPackage: String,
        candidatePackage: String,
        installedVersion: Long,
        candidateVersion: Long,
        installedSigners: Set<String>,
        candidateSigners: Set<String>
    ): Boolean = installedPackage == candidatePackage &&
        candidateVersion > installedVersion &&
        installedSigners.isNotEmpty() &&
        installedSigners == candidateSigners
}
