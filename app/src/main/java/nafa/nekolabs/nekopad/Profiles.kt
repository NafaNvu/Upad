package nafa.nekolabs.nekopad

import android.content.Context
import org.json.JSONObject

/** Titik layar untuk satu kontrol. x,y = pecahan lebar/tinggi layar; size = pecahan sisi terpendek layar. */
class Marker(var x: Float, var y: Float, var size: Float, var on: Boolean)

object Profiles {
    val KEYS = listOf(
        "b0" to "A", "b1" to "B", "b2" to "X", "b3" to "Y",
        "b4" to "L1", "b5" to "R1", "b12" to "L2", "b13" to "R2",
        "b6" to "SEL", "b7" to "START", "b8" to "L3", "b9" to "R3", "b10" to "HOME", "b11" to "SHARE",
        "du" to "↑", "dd" to "↓", "dl" to "←", "dr" to "→",
        "sl" to "Stick L", "sr" to "Stick R"
    )

    private fun defaults(): LinkedHashMap<String, Marker> {
        val m = LinkedHashMap<String, Marker>()
        fun put(k: String, x: Float, y: Float, s: Float, on: Boolean) { m[k] = Marker(x, y, s, on) }
        put("b0", .88f, .75f, .045f, true); put("b1", .94f, .62f, .045f, true)
        put("b2", .82f, .62f, .045f, true); put("b3", .88f, .49f, .045f, true)
        put("b4", .08f, .15f, .045f, true); put("b5", .92f, .15f, .045f, true)
        put("b12", .08f, .05f, .045f, true); put("b13", .92f, .05f, .045f, true)
        put("b6", .42f, .9f, .04f, true); put("b7", .58f, .9f, .04f, true)
        put("b8", .30f, .9f, .04f, false); put("b9", .70f, .9f, .04f, false)
        put("b10", .5f, .1f, .04f, false); put("b11", .5f, .2f, .04f, false)
        put("du", .15f, .5f, .04f, false); put("dd", .15f, .9f, .04f, false)
        put("dl", .06f, .7f, .04f, false); put("dr", .24f, .7f, .04f, false)
        put("sl", .17f, .70f, .10f, true); put("sr", .70f, .70f, .10f, true)
        return m
    }

    fun load(ctx: Context, slot: Int): LinkedHashMap<String, Marker> {
        val m = defaults()
        val js = ctx.getSharedPreferences("nekopad", Context.MODE_PRIVATE).getString("map$slot", null) ?: return m
        try {
            val o = JSONObject(js)
            for (k in m.keys) {
                val a = o.optJSONArray(k) ?: continue
                m[k] = Marker(a.getDouble(0).toFloat(), a.getDouble(1).toFloat(), a.getDouble(2).toFloat(), a.getBoolean(3))
            }
        } catch (_: Exception) {
        }
        return m
    }

    fun save(ctx: Context, slot: Int, m: Map<String, Marker>) {
        val o = JSONObject()
        for ((k, v) in m) {
            o.put(k, org.json.JSONArray().put(v.x.toDouble()).put(v.y.toDouble()).put(v.size.toDouble()).put(v.on))
        }
        ctx.getSharedPreferences("nekopad", Context.MODE_PRIVATE).edit().putString("map$slot", o.toString()).apply()
    }
}
