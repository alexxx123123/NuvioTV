package com.nuvio.tv.updater

import com.nuvio.tv.data.remote.dto.GitHubReleaseDto
import com.nuvio.tv.data.remote.dto.GitHubAssetDto

internal object ReleaseSelector {
    private val prereleaseNamePattern = Regex(
        "(?:^|[\\s._-])(alpha|beta|rc|preview)(?:[\\s._-]|$)",
        RegexOption.IGNORE_CASE
    )

    fun eligibleReleases(
        releases: List<GitHubReleaseDto>,
        channel: UpdateChannel,
        forkOnly: Boolean = false
    ): List<GitHubReleaseDto> = releases
        .asSequence()
        .filterNot(GitHubReleaseDto::draft)
        .filter { !forkOnly || forkAsset(it) != null }
        .mapNotNull { release ->
            val version = releaseVersion(release) ?: return@mapNotNull null
            ReleaseCandidate(
                release = release,
                version = version,
                prerelease = isPrerelease(release, version)
            )
        }
        .filter { candidate -> channel == UpdateChannel.BETA || !candidate.prerelease }
        .sortedByDescending(ReleaseCandidate::version)
        .map(ReleaseCandidate::release)
        .toList()

    /** Only the permanently signed fork publication workflow produces this exact release asset. */
    fun forkAsset(release: GitHubReleaseDto): GitHubAssetDto? {
        val tag = release.tagName ?: return null
        if (!Regex("v1\\.0\\.[1-9][0-9]*").matches(tag) || release.draft || release.prerelease) return null
        val name = "NuvioTV-fork-universal.apk"
        val url = "https://github.com/alexxx123123/NuvioTV/releases/download/$tag/$name"
        return release.assets.singleOrNull { it.name == name && it.browserDownloadUrl == url }
    }

    private fun releaseVersion(release: GitHubReleaseDto): SemanticVersion? =
        VersionUtils.parse(release.tagName) ?: VersionUtils.parse(release.name)

    private fun isPrerelease(
        release: GitHubReleaseDto,
        version: SemanticVersion
    ): Boolean = release.prerelease ||
        version.prerelease.isNotEmpty() ||
        prereleaseNamePattern.containsMatchIn(release.name.orEmpty())

    private data class ReleaseCandidate(
        val release: GitHubReleaseDto,
        val version: SemanticVersion,
        val prerelease: Boolean
    )
}

