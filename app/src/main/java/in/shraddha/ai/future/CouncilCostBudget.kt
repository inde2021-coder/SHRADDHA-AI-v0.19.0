package `in`.shraddha.ai.future

import android.content.Context
import org.json.JSONArray
import java.time.YearMonth
import java.time.ZoneOffset

/** Local monthly hard-stop for Main Brain council spend. Prices are user supplied. */
object CouncilCostBudget {
    private const val PREFS = "council_cost_budget"
    private const val KEY_LIMIT = "monthly_limit_usd"
    private const val KEY_PRICES = "model_prices"
    private const val KEY_MONTH = "usage_month"
    private const val KEY_SPEND = "month_spend_usd"
    private const val KEY_UNKNOWN = "unknown_usage_seen"
    data class Settings(val monthlyLimitUsd: Double, val pricesJson: String)
    private fun readLimit(p: android.content.SharedPreferences): Double =
        p.getString(KEY_LIMIT, null)?.toDoubleOrNull() ?: p.getFloat(KEY_LIMIT, 0f).toDouble()

    private fun readSpend(p: android.content.SharedPreferences): Double =
        p.getString(KEY_SPEND, null)?.toDoubleOrNull() ?: p.getFloat(KEY_SPEND, 0f).toDouble()

    fun settings(context: Context): Settings {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return Settings(readLimit(p), p.getString(KEY_PRICES, "[]") ?: "[]")
    }

    fun saveSettings(context: Context, monthlyLimitUsd: Double, pricesJson: String) {
        require(monthlyLimitUsd.isFinite() && monthlyLimitUsd >= 0.0 && monthlyLimitUsd <= 1_000_000.0) { "Monthly budget must be between 0 and 1,000,000 USD." }
        val parsed = JSONArray(pricesJson)
        require(parsed.length() <= 100) { "At most 100 model prices can be configured." }
        val seen = mutableSetOf<String>()
        repeat(parsed.length()) { i ->
            val item = parsed.getJSONObject(i)
            val provider = item.getString("provider").trim().uppercase()
            val model = item.getString("model").trim()
            val input = item.getDouble("inputUsdPerMillionTokens")
            val output = item.getDouble("outputUsdPerMillionTokens")
            require(provider.isNotBlank() && model.isNotBlank())
            require(input.isFinite() && output.isFinite() && input >= 0.0 && output >= 0.0)
            require(seen.add("$provider|${model.lowercase()}")) { "Duplicate provider/model price: $provider / $model" }
        }
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_LIMIT, monthlyLimitUsd.toString()).putString(KEY_PRICES, parsed.toString()).apply()
    }

    /** Fail closed before dispatch when the configured monthly ceiling is already reached. */
    @Synchronized
    fun ensureBudgetAllowsCall(context: Context, provider: String, model: String? = null) {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val limit = readLimit(p)
        if (limit <= 0.0) return
        val month = YearMonth.now(ZoneOffset.UTC).toString()
        if (p.getString(KEY_MONTH, null) != month) {
            check(p.edit().putString(KEY_MONTH, month).putString(KEY_SPEND, "0.0")
                .putBoolean(KEY_UNKNOWN, false).commit()) { "Could not initialize monthly API budget state." }
        }
        check(!p.getBoolean(KEY_UNKNOWN, false)) {
            "Monthly API budget is paused because earlier provider usage could not be priced. Review model pricing before another cloud call."
        }
        val spent = readSpend(p)
        check(spent < limit) {
            "Monthly API budget reached: estimated spend USD $spent is at or above configured limit USD $limit."
        }
        val prices = JSONArray(p.getString(KEY_PRICES, "[]") ?: "[]")
        val providerPrices = (0 until prices.length()).map { prices.getJSONObject(it) }
            .filter { it.optString("provider").equals(provider, true) }
        check(providerPrices.isNotEmpty()) {
            "Monthly API budget is enabled, but no model price is configured for $provider. Add the provider's exact model rates in Settings before sending a request."
        }
        if (!model.isNullOrBlank()) {
            check(providerPrices.any { it.optString("model").equals(model, true) }) {
                "Monthly API budget is enabled, but no exact price is configured for $provider/$model. The request was blocked before provider dispatch."
            }
        }
    }

    /** Live voice and streamed requests without reliable token counters cannot run under a hard spend ceiling. */
    fun requireUsageCountersAvailable(context: Context, feature: String) {
        val limit = settings(context).monthlyLimitUsd
        if (limit > 0.0) {
            throw IllegalStateException(
                "Monthly API spend limit is enabled, but $feature does not expose reliable provider token usage. Disable the spend limit or use a metered text request."
            )
        }
    }

    @Synchronized
    fun recordUsageAndEnforce(context: Context, usage: com.Lia.assistant.voice.ProviderTokenUsage) {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val limit = readLimit(p)
        if (limit <= 0.0) return
        val month = YearMonth.now(ZoneOffset.UTC).toString()
        if (p.getString(KEY_MONTH, null) != month) {
            check(p.edit().putString(KEY_MONTH, month).putString(KEY_SPEND, "0.0").putBoolean(KEY_UNKNOWN, false).commit()) {
                "Could not initialize monthly API budget state."
            }
        }
        val prices = JSONArray(p.getString(KEY_PRICES, "[]") ?: "[]")
        val price = (0 until prices.length()).map { prices.getJSONObject(it) }.firstOrNull {
            it.optString("provider").equals(usage.provider, true) && it.optString("model").equals(usage.model, true)
        }
        if (price == null) {
            p.edit().putBoolean(KEY_UNKNOWN, true).commit()
            throw IllegalStateException("Monthly API budget is enabled, but no price is configured for ${usage.provider}/${usage.model}. Add its exact rates in Settings; further council calls are stopped.")
        }
        if (p.getBoolean(KEY_UNKNOWN, false)) throw IllegalStateException("Monthly API budget is paused because an earlier model usage had no configured price. Update the price table and start a new council task.")
        val added = usage.inputTokens.toDouble() * price.getDouble("inputUsdPerMillionTokens") / 1_000_000.0 +
            usage.outputTokens.toDouble() * price.getDouble("outputUsdPerMillionTokens") / 1_000_000.0
        require(added.isFinite() && added >= 0.0) { "Token cost calculation is invalid." }
        val updated = readSpend(p) + added
        require(updated.isFinite()) { "Monthly API spend overflowed." }
        check(p.edit().putString(KEY_SPEND, updated.toString()).commit()) { "Could not persist monthly API spend; further cloud calls are blocked." }
        if (updated > limit) throw IllegalStateException("Monthly API budget exceeded: estimated spend USD ${updated} is above configured limit USD ${limit}. Further council provider calls are stopped.")
    }

    /** Cloud gateways without token evidence must stop budgeted work instead of bypassing the cap. */
    fun stopIfUsageUnknown(context: Context, provider: String, model: String?) {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (readLimit(p) <= 0.0) return
        val month = YearMonth.now(ZoneOffset.UTC).toString()
        if (p.getString(KEY_MONTH, null) != month) {
            check(p.edit().putString(KEY_MONTH, month).putString(KEY_SPEND, "0.0").putBoolean(KEY_UNKNOWN, false).commit()) {
                "Could not initialize monthly API budget state."
            }
        }
        check(p.edit().putBoolean(KEY_UNKNOWN, true).commit()) { "Could not persist unknown provider usage state." }
        throw IllegalStateException("Monthly API budget is enabled, but the HTTPS gateway returned no token usage for $provider/${model ?: "unknown model"}. The call may already have been billed; further council calls are stopped until usage pricing is reviewed.")
    }

    fun monthlySpendUsd(context: Context): Double {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return if (p.getString(KEY_MONTH, null) == YearMonth.now(ZoneOffset.UTC).toString()) readSpend(p) else 0.0
    }
}