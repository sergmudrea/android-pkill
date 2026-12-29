package io.github.sergmudrea.pkill.rules

enum class Policy(val ru: String) {
    ALLOW("запускать автоматом"),
    ASK("спрашивать"),
    DENY("запрещать"),
}

/**
 * @param key package name (applies to all its processes), exact process name ("com.foo:push"),
 *            or native binary name ("minerd").
 * @param harden also deny background execution through appops (RUN_ANY_IN_BACKGROUND).
 */
data class Rule(val key: String, val policy: Policy, val harden: Boolean = false)

data class Decision(val policy: Policy, val ruleKey: String?, val reason: String)

/** Pure decision logic for a process start; unit-tested. */
object Decider {
    fun decide(
        process: String,
        uid: Int,
        rules: Map<String, Rule>,
        defaultPolicy: Policy,
        protectSystem: Boolean,
        protectedPkgs: Set<String>,
        tempAllowed: Set<String>,
    ): Decision {
        val pkg = process.substringBefore(':')
        if (pkg in protectedPkgs) return Decision(Policy.ALLOW, null, "защищённый пакет")
        if (process in tempAllowed || pkg in tempAllowed) return Decision(Policy.ALLOW, null, "временно разрешено")
        rules[process]?.let { return Decision(it.policy, it.key, "правило процесса") }
        rules[pkg]?.let { return Decision(it.policy, it.key, "правило пакета") }
        if (protectSystem && uid >= 0 && uid % 100_000 < 10_000) return Decision(Policy.ALLOW, null, "системный uid")
        return Decision(defaultPolicy, null, "политика по умолчанию")
    }
}
