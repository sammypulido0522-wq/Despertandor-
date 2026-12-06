package com.samuel.despertador

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId

/**
 * Una alarma guardada por el usuario.
 *
 * days: 1 = lunes ... 7 = domingo. Si está vacío, la alarma suena una sola vez.
 */
data class Alarm(
    val id: Int,
    val hour: Int,
    val minute: Int,
    val days: Set<Int> = emptySet(),
    val enabled: Boolean = true,
    val label: String = "",
    val difficulty: Int = 1,     // 0 = sin reto, 1 = fácil, 2 = media, 3 = difícil
    val problems: Int = 2,       // cuántas operaciones hay que resolver
    val stepMinutes: Int = 10,   // minutos entre la etapa 1, la 2 y la 3
    val capMinutes: Int = 15,    // cuánto suena la etapa 3 antes de silenciarse sola
    val oneShotAt: Long = 0L,    // hora exacta (solo para la alarma de prueba)
    val isTest: Boolean = false,
    val wakeCheck: Boolean = true  // a los 5 y 10 min de apagarla, comprueba que sigas despierto
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("hour", hour)
        put("minute", minute)
        put("days", JSONArray(days.sorted()))
        put("enabled", enabled)
        put("label", label)
        put("difficulty", difficulty)
        put("problems", problems)
        put("stepMinutes", stepMinutes)
        put("capMinutes", capMinutes)
        put("oneShotAt", oneShotAt)
        put("isTest", isTest)
        put("wakeCheck", wakeCheck)
    }

    companion object {
        fun fromJson(o: JSONObject): Alarm {
            val d = mutableSetOf<Int>()
            val arr = o.optJSONArray("days")
            if (arr != null) for (i in 0 until arr.length()) d.add(arr.getInt(i))
            return Alarm(
                id = o.getInt("id"),
                hour = o.getInt("hour"),
                minute = o.getInt("minute"),
                days = d,
                enabled = o.optBoolean("enabled", true),
                label = o.optString("label", ""),
                difficulty = if (o.has("difficulty")) o.optInt("difficulty", 1)
                else if (o.optBoolean("challenge", true)) 3 else 0,
                problems = o.optInt("problems", 2).coerceIn(1, 3),
                stepMinutes = o.optInt("stepMinutes", 10),
                capMinutes = o.optInt("capMinutes", 15),
                oneShotAt = o.optLong("oneShotAt", 0L),
                isTest = o.optBoolean("isTest", false),
                wakeCheck = o.optBoolean("wakeCheck", true)
            )
        }
    }
}

/** Estado de la alarma que está sonando (o pospuesta) en este momento. */
data class Ringing(
    val alarmId: Int,
    val stage: Int,
    val originalVolume: Int,   // volumen de alarma que tenía el usuario, para devolverlo al final
    val snoozeCount: Int,
    val snoozedUntil: Long,    // 0 si no está pospuesta
    val startedAt: Long
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("alarmId", alarmId)
        put("stage", stage)
        put("originalVolume", originalVolume)
        put("snoozeCount", snoozeCount)
        put("snoozedUntil", snoozedUntil)
        put("startedAt", startedAt)
    }

    companion object {
        fun fromJson(o: JSONObject) = Ringing(
            alarmId = o.getInt("alarmId"),
            stage = o.optInt("stage", 1),
            originalVolume = o.optInt("originalVolume", -1),
            snoozeCount = o.optInt("snoozeCount", 0),
            snoozedUntil = o.optLong("snoozedUntil", 0L),
            startedAt = o.optLong("startedAt", 0L)
        )
    }
}

/**
 * Guarda todo en el "almacenamiento protegido del dispositivo".
 * Así la alarma también funciona si el celular se reinició y todavía no se ha desbloqueado.
 */
object Store {
    private const val FILE = "despertador"

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.createDeviceProtectedStorageContext().getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun alarms(ctx: Context): List<Alarm> {
        val raw = prefs(ctx).getString("alarms", "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { Alarm.fromJson(arr.getJSONObject(it)) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun saveAll(ctx: Context, list: List<Alarm>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        prefs(ctx).edit().putString("alarms", arr.toString()).commit()
    }

    fun get(ctx: Context, id: Int): Alarm? = alarms(ctx).firstOrNull { it.id == id }

    fun upsert(ctx: Context, alarm: Alarm) {
        val list = alarms(ctx).filter { it.id != alarm.id } + alarm
        saveAll(ctx, list.sortedBy { it.hour * 60 + it.minute })
    }

    fun delete(ctx: Context, id: Int) {
        saveAll(ctx, alarms(ctx).filter { it.id != id })
    }

    fun nextId(ctx: Context): Int {
        val p = prefs(ctx)
        val n = p.getInt("next_id", 1)
        p.edit().putInt("next_id", n + 1).commit()
        return n
    }

    fun ringing(ctx: Context): Ringing? {
        val raw = prefs(ctx).getString("ringing", null) ?: return null
        return try {
            Ringing.fromJson(JSONObject(raw))
        } catch (e: Exception) {
            null
        }
    }

    fun saveRinging(ctx: Context, r: Ringing) {
        prefs(ctx).edit().putString("ringing", r.toJson().toString()).commit()
    }

    fun clearRinging(ctx: Context) {
        prefs(ctx).edit().remove("ringing").commit()
    }

    /** Comprobación de despertar en curso (o null). */
    fun check(ctx: Context): JSONObject? = try {
        prefs(ctx).getString("wcheck", null)?.let { JSONObject(it) }
    } catch (e: Exception) {
        null
    }

    fun saveCheck(ctx: Context, o: JSONObject) {
        prefs(ctx).edit().putString("wcheck", o.toString()).commit()
    }

    fun clearCheck(ctx: Context) {
        prefs(ctx).edit().remove("wcheck").commit()
    }

    fun flag(ctx: Context, key: String): Boolean = prefs(ctx).getBoolean(key, false)

    fun setFlag(ctx: Context, key: String, value: Boolean) {
        prefs(ctx).edit().putBoolean(key, value).apply()
    }
}

/** Formatos de hora y días en español. */
object Fmt {
    private val DAYS_SHORT = arrayOf("L", "M", "X", "J", "V", "S", "D")
    private val DAYS_NAME = arrayOf("lun", "mar", "mié", "jue", "vie", "sáb", "dom")

    /** Siempre en formato de 12 horas con a. m. y p. m. */
    fun hm(ctx: Context, hour: Int, minute: Int): String {
        val (t, ampm) = parts(hour, minute)
        return "$t $ampm"
    }

    /** "6:30" y "a. m." por separado, para mostrar la hora grande y el a. m./p. m. pequeño. */
    fun parts(hour: Int, minute: Int): Pair<String, String> {
        val h12 = if (hour % 12 == 0) 12 else hour % 12
        val ampm = if (hour < 12) "a. m." else "p. m."
        return Pair(String.format("%d:%02d", h12, minute), ampm)
    }

    fun difficultyName(d: Int): String = when (d) {
        0 -> "Sin reto"
        1 -> "Reto fácil"
        2 -> "Reto medio"
        else -> "Reto difícil"
    }

    fun time(ctx: Context, millis: Long): String {
        val z = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
        return hm(ctx, z.hour, z.minute)
    }

    fun dayAndTime(ctx: Context, millis: Long): String {
        val z = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
        return DAYS_NAME[z.dayOfWeek.value - 1] + " " + hm(ctx, z.hour, z.minute)
    }

    fun days(days: Set<Int>): String = when {
        days.isEmpty() -> "Una sola vez"
        days.size == 7 -> "Todos los días"
        days == setOf(1, 2, 3, 4, 5) -> "Lunes a viernes"
        days == setOf(6, 7) -> "Fines de semana"
        else -> days.sorted().joinToString(" ") { DAYS_SHORT[it - 1] }
    }

    fun shortDay(index: Int): String = DAYS_SHORT[index]

    fun inHowLong(millis: Long): String {
        val mins = ((millis - System.currentTimeMillis()) / 60_000L).coerceAtLeast(0)
        val h = mins / 60
        val m = mins % 60
        return when {
            h >= 24 -> "en ${h / 24} d ${h % 24} h"
            h > 0 -> "en $h h $m min"
            m > 0 -> "en $m min"
            else -> "en menos de 1 min"
        }
    }
}
