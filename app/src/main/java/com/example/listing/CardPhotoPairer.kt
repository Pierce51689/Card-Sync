package com.example.listing

import java.util.Locale

data class NamedPhotoRef(
    val uriString: String,
    val displayName: String,
)

data class PairedCardPhoto(
    val frontUriString: String,
    val frontDisplayName: String,
    val backUriString: String = "",
    val backDisplayName: String = "",
) {
    val hasBack: Boolean get() = backUriString.isNotBlank()
}

/**
 * Pure-Kotlin helper that pairs front/back card photos selected together in a batch
 * (e.g. `charizard_front.jpg` + `charizard_back.jpg`, `card1-front.png` + `card1-back.png`,
 * `card1_f.webp` + `card1_b.webp`). Unpaired fronts and orphan backs are preserved as
 * standalone entries so no selected photo is ever silently dropped.
 */
object CardPhotoPairer {

    private val frontSuffixRegex = Regex("""(?i)(.*?)(?:[_\-\s]+(front|f))$""")
    private val backSuffixRegex = Regex("""(?i)(.*?)(?:[_\-\s]+(back|b))$""")

    fun pairByDisplayName(refs: List<NamedPhotoRef>): List<PairedCardPhoto> {
        if (refs.isEmpty()) return emptyList()

        val result = mutableListOf<PairedCardPhoto>()
        val frontIndexByKey = mutableMapOf<String, Int>()
        val backIndexByKey = mutableMapOf<String, Int>()

        for (ref in refs) {
            if (ref.uriString.isBlank()) continue
            val stem = extractStem(ref.displayName.ifBlank { ref.uriString.substringAfterLast('/') })
            val frontKey = extractFrontKey(stem)
            val backKey = if (frontKey == null) extractBackKey(stem) else null

            when {
                frontKey != null -> {
                    val orphanBackIdx = backIndexByKey.remove(frontKey)
                    if (orphanBackIdx != null) {
                        val existing = result[orphanBackIdx]
                        result[orphanBackIdx] = PairedCardPhoto(
                            frontUriString = ref.uriString,
                            frontDisplayName = ref.displayName,
                            backUriString = existing.frontUriString,
                            backDisplayName = existing.frontDisplayName,
                        )
                    } else {
                        val idx = result.size
                        result.add(PairedCardPhoto(frontUriString = ref.uriString, frontDisplayName = ref.displayName))
                        frontIndexByKey[frontKey] = idx
                    }
                }
                backKey != null -> {
                    val matchingFrontIdx = frontIndexByKey.remove(backKey)
                    if (matchingFrontIdx != null) {
                        val existing = result[matchingFrontIdx]
                        result[matchingFrontIdx] = existing.copy(
                            backUriString = ref.uriString,
                            backDisplayName = ref.displayName,
                        )
                    } else {
                        // Preserve orphan back so it is never silently discarded until a matching front arrives.
                        val idx = result.size
                        result.add(PairedCardPhoto(frontUriString = ref.uriString, frontDisplayName = ref.displayName))
                        backIndexByKey[backKey] = idx
                    }
                }
                else -> {
                    result.add(PairedCardPhoto(frontUriString = ref.uriString, frontDisplayName = ref.displayName))
                }
            }
        }
        return result
    }

    fun pairUriStrings(uriStrings: List<String>): List<PairedCardPhoto> =
        pairByDisplayName(
            uriStrings.map { uri ->
                NamedPhotoRef(
                    uriString = uri,
                    displayName = uri.substringAfterLast('/').substringBefore('?'),
                )
            }
        )

    private fun extractStem(fileName: String): String {
        val base = fileName.substringAfterLast('/').substringAfterLast('\\').substringBefore('?')
        val dot = base.lastIndexOf('.')
        return if (dot > 0) base.substring(0, dot) else base
    }

    private fun extractFrontKey(stem: String): String? {
        val match = frontSuffixRegex.matchEntire(stem.trim()) ?: return null
        val key = normalizeKey(match.groupValues[1])
        return key.ifBlank { null }
    }

    private fun extractBackKey(stem: String): String? {
        val match = backSuffixRegex.matchEntire(stem.trim()) ?: return null
        val key = normalizeKey(match.groupValues[1])
        return key.ifBlank { null }
    }

    private fun normalizeKey(raw: String): String =
        raw.trim().lowercase(Locale.US).replace(Regex("""[_\-\s]+"""), "_")
}
