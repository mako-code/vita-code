package dev.mako.vita.protocol

/** A warning still offers the models of the backends that report no problem of their own, or those of an earlier check. */
private fun offersModels(agent: ServerProvider): Boolean {
    if (agent.status == "ready") return true
    if (agent.status == "warning") {
        val usable = agent.backends.orEmpty().filter { it.unavailableReason == null }.mapNotNullTo(HashSet()) { it.name }
        if (agent.models.any { it.subProvider in usable }) return true
    }
    if (agent.backends != null) return false
    if (agent.modelsRetained) return true
    return agent.status == "warning" && agent.installed && agent.signedIn && agent.models.isNotEmpty()
}

/**
 * Whether a computer has an agent that can start a thread in this project. Null while nobody can say:
 * it is not connected, or the first check of an agent has not come back.
 */
fun agentReady(connected: Boolean, config: ServerConfig?, projectId: String): Boolean? {
    if (!connected || config == null) return null
    val overrides = config.settings["projectSettingsOverrides"].obj()?.get(projectId).obj()?.get("providerInstances").obj()
    val allowed = config.policy?.limits?.get("providers").obj()?.get("allowedDrivers").arr()?.mapNotNull { it.str() }
    val usable = config.providers.filter { agent ->
        (allowed == null || agent.driver in allowed) && (overrides?.get(agent.instanceId).obj()?.get("enabled").bool() ?: agent.enabled) &&
            agent.available && agent.auth.status != "unauthenticated"
    }
    if (usable.any(::offersModels)) return true
    val waiting = usable.any { it.status == "disabled" || (it.status == "warning" && (!it.installed || it.version == null)) }
    return if (waiting) null else false
}

/**
 * Where a new thread opens when nobody picked a computer: at [asked], unless its computer has no agent
 * for it and another one of the same project does.
 */
fun withAgent(asked: ProjectMember, members: List<ProjectMember>, ready: (ProjectMember) -> Boolean?): ProjectMember {
    if (ready(asked) != false) return asked
    val able = members.filter { it.environmentId != asked.environmentId && it.project.archivedAt == null && ready(it) == true }
    return able.find { it.project.repositoryIdentity?.rootPath?.trimEnd('/') == it.project.workspaceRoot.trimEnd('/') } ?: able.firstOrNull() ?: asked
}
