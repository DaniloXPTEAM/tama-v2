// SPDX-License-Identifier: GPL-3.0-or-later
package com.openminis.app.data.model

// Structural inputs for the real settings store and the runner. None is a provider client.
data class Model(val id: String, val displayName: String = id)
data class ModelEntry(
    val id: String,
    val providerInstanceId: String,
    val model: Model,
    val baseModel: Model = model,
)
data class ModelGroup(val id: String, val name: String, val memberEntryIds: List<String>)

enum class FixtureType { FIXTURE }
data class ProviderInstance(
    val id: String,
    val isEnabled: Boolean = true,
    val providerType: FixtureType = FixtureType.FIXTURE,
    val credentialType: FixtureType = FixtureType.FIXTURE,
    val effectiveBaseURL: String? = null,
    val useResponsesAPI: Boolean = false,
    val azureMode: Boolean = false,
    val imageEndpointMode: FixtureType = FixtureType.FIXTURE,
)
enum class ThinkingLevel { OFF }
enum class FallbackStrategy { FIXTURE }

/** The usage payload is not involved in provenance fields or the scheduler. */
class LLMUsage
