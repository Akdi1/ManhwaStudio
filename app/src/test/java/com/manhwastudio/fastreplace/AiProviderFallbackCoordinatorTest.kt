package com.manhwakings.fastreplace

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AiProviderFallbackCoordinatorTest {

    @Test
    fun fallsBackInPriorityOrderButSkipsProvidersWithoutConsent() = runBlocking {
        val coordinator = AiProviderFallbackCoordinator()
        val attempted = mutableListOf<AiProvider>()

        val result = coordinator.execute(
            consentedProviders = setOf(AiProvider.GEMINI, AiProvider.CLAUDE),
            preferredProvider = AiProvider.GEMINI
        ) { provider ->
            attempted += provider
            if (provider == AiProvider.GEMINI) {
                throw AiProviderRequestException(
                    AiProviderFailureKind.QUOTA_EXHAUSTED,
                    "Quota exhausted"
                )
            }
            "analysis"
        }

        assertEquals(listOf(AiProvider.GEMINI, AiProvider.CLAUDE), attempted)
        assertEquals(AiProvider.CLAUDE, result.provider)
        assertEquals(attempted, result.attemptedProviders)
        assertEquals("analysis", result.value)
    }

    @Test
    fun startsFromPreferredProviderAndWrapsAroundPriorityOrder() = runBlocking {
        val coordinator = AiProviderFallbackCoordinator()
        val attempted = mutableListOf<AiProvider>()

        val result = coordinator.execute(
            consentedProviders = AiProvider.values().toSet(),
            preferredProvider = AiProvider.CLAUDE
        ) { provider ->
            attempted += provider
            if (provider != AiProvider.CHATGPT) {
                throw AiProviderRequestException(
                    AiProviderFailureKind.RATE_LIMITED,
                    "Temporarily unavailable"
                )
            }
            provider.title
        }

        assertEquals(
            listOf(AiProvider.CLAUDE, AiProvider.GEMINI, AiProvider.CHATGPT),
            attempted
        )
        assertEquals(AiProvider.CHATGPT, result.provider)
    }

    @Test
    fun doesNotHideAuthenticationFailuresWithFallback() = runBlocking {
        val coordinator = AiProviderFallbackCoordinator()
        val attempted = mutableListOf<AiProvider>()

        assertThrows(AiProviderRequestException::class.java) {
            runBlocking {
                coordinator.execute(
                    consentedProviders = AiProvider.values().toSet(),
                    preferredProvider = AiProvider.GEMINI
                ) { provider ->
                    attempted += provider
                    throw AiProviderRequestException(
                        AiProviderFailureKind.AUTHENTICATION,
                        "Invalid key"
                    )
                }
            }
        }

        assertEquals(listOf(AiProvider.GEMINI), attempted)
    }

    @Test
    fun refusesToCallAnyProviderWhenUserHasNotConsented() = runBlocking {
        val coordinator = AiProviderFallbackCoordinator()
        val attempted = mutableListOf<AiProvider>()

        val failure = runCatching {
            coordinator.execute(
                consentedProviders = emptySet(),
                preferredProvider = AiProvider.GEMINI
            ) { provider ->
                attempted += provider
                "must not run"
            }
        }.exceptionOrNull()

        assertEquals("لا توجد موافقة سحابية لأي محرك", failure?.message)
        assertEquals(emptyList<AiProvider>(), attempted)
    }

    @Test
    fun doesNotFallbackForUnknownProviderFailures() = runBlocking {
        val coordinator = AiProviderFallbackCoordinator()
        val attempted = mutableListOf<AiProvider>()

        val failure = runCatching {
            coordinator.execute(
                consentedProviders = AiProvider.values().toSet(),
                preferredProvider = AiProvider.GEMINI
            ) { provider ->
                attempted += provider
                throw AiProviderRequestException(
                    AiProviderFailureKind.UNKNOWN,
                    "Unexpected provider response"
                )
            }
        }.exceptionOrNull()

        assertEquals(AiProviderFailureKind.UNKNOWN,
            (failure as? AiProviderRequestException)?.kind)
        assertEquals(listOf(AiProvider.GEMINI), attempted)
    }
}
