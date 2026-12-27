package com.manhwakings.fastreplace

/**
 * Failures that may justify trying the next provider without changing the task input.
 * Invalid requests and arbitrary exceptions are deliberately not hidden by fallback.
 */
enum class AiProviderFailureKind {
    QUOTA_EXHAUSTED,
    RATE_LIMITED,
    BILLING_REQUIRED,
    TEMPORARILY_UNAVAILABLE,
    PROVIDER_NETWORK_ERROR,
    INVALID_REQUEST,
    AUTHENTICATION,
    CONTENT_REJECTED,
    UNKNOWN
}

class AiProviderRequestException(
    val kind: AiProviderFailureKind,
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)

data class AiProviderExecution<T>(
    val provider: AiProvider,
    val value: T,
    val attemptedProviders: List<AiProvider>
)

/**
 * Tries providers in the configured priority order, but only when the user has explicitly
 * consented to that provider for this task. The caller controls zero-budget policy by
 * passing only providers that are actually available and permitted for the current account.
 *
 * The caller must pass only providers covered by the user's explicit cloud-consent.
 * Provider adapters should throw AiProviderRequestException for known API failures.
 * This class does not upload files, store credentials, or infer user consent.
 */
class AiProviderFallbackCoordinator(
    private val priority: List<AiProvider> = listOf(
        AiProvider.GEMINI,
        AiProvider.CHATGPT,
        AiProvider.CLAUDE
    )
) {
    init {
        require(priority.isNotEmpty()) { "يجب تحديد محرك واحد على الأقل" }
        require(priority.distinct().size == priority.size) { "ترتيب المحركات يحتوي على تكرار" }
    }

    suspend fun <T> execute(
        consentedProviders: Set<AiProvider>,
        preferredProvider: AiProvider = AiProvider.GEMINI,
        request: suspend (AiProvider) -> T
    ): AiProviderExecution<T> {
        val startIndex = priority.indexOf(preferredProvider).takeIf { it >= 0 } ?: 0
        val ordered = priority.drop(startIndex) + priority.take(startIndex)
        val eligible = ordered.filter { it in consentedProviders }
        require(eligible.isNotEmpty()) { "لا توجد موافقة سحابية لأي محرك" }

        val attempted = mutableListOf<AiProvider>()
        var lastFailure: AiProviderRequestException? = null

        for (provider in eligible) {
            attempted += provider
            try {
                return AiProviderExecution(provider, request(provider), attempted.toList())
            } catch (failure: AiProviderRequestException) {
                if (!isFallbackEligible(failure.kind)) throw failure
                lastFailure = failure
            }
        }

        throw AiProviderRequestException(
            lastFailure?.kind ?: AiProviderFailureKind.UNKNOWN,
            "تعذّر إكمال المرحلة: جميع المحركات المصرّح بها غير متاحة.",
            lastFailure
        )
    }

    private fun isFallbackEligible(kind: AiProviderFailureKind): Boolean = when (kind) {
        AiProviderFailureKind.QUOTA_EXHAUSTED,
        AiProviderFailureKind.RATE_LIMITED,
        AiProviderFailureKind.BILLING_REQUIRED,
        AiProviderFailureKind.TEMPORARILY_UNAVAILABLE,
        AiProviderFailureKind.PROVIDER_NETWORK_ERROR -> true
        AiProviderFailureKind.INVALID_REQUEST,
        AiProviderFailureKind.AUTHENTICATION,
        AiProviderFailureKind.CONTENT_REJECTED,
        AiProviderFailureKind.UNKNOWN -> false
    }
}
