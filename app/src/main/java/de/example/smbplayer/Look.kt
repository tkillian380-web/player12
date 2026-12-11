package de.example.smbplayer

import android.content.Context
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/**
 * Einstellbares Farbschema (angelehnt an foobar2000).
 * hue/accentHue: 0..360, sat/light/contrast: siehe Regler im Farben-Dialog.
 * contrast > 0: jede zweite Zeile heller, < 0: dunkler.
 */
data class Look(
    val hue: Float = 35f,
    val sat: Float = 0.9f,
    val light: Float = 0.15f,
    val contrast: Float = 0.03f,
    val accentHue: Float = 72f
) {
    private fun lv(delta: Float): Color =
        Color.hsl(hue, sat.coerceIn(0f, 1f), (light + delta).coerceIn(0f, 0.95f))

    fun bg(): Color = lv(0f)
    fun rowAlt(): Color = lv(contrast)
    fun accent(): Color = Color.hsl(accentHue, 0.9f, 0.5f)

    fun scheme(): ColorScheme {
        val acc = accent()
        val text = Color.hsl(hue, (sat * 0.4f).coerceIn(0f, 1f), 0.9f)
        val textDim = Color.hsl(hue, (sat * 0.3f).coerceIn(0f, 1f), 0.72f)
        return darkColorScheme(
            primary = acc,
            onPrimary = Color.hsl(accentHue, 0.9f, 0.08f),
            primaryContainer = Color.hsl(accentHue, 0.6f, 0.22f),
            onPrimaryContainer = Color.hsl(accentHue, 0.9f, 0.85f),
            secondary = acc,
            onSecondary = Color.hsl(accentHue, 0.9f, 0.08f),
            secondaryContainer = Color.hsl(accentHue, 0.5f, 0.24f),
            onSecondaryContainer = Color.hsl(accentHue, 0.9f, 0.88f),
            tertiary = acc,
            background = bg(),
            onBackground = text,
            surface = bg(),
            onSurface = text,
            surfaceVariant = lv(0.07f),
            onSurfaceVariant = textDim,
            surfaceTint = bg(),
            surfaceContainerLowest = lv(-0.04f),
            surfaceContainerLow = lv(0.01f),
            surfaceContainer = lv(0.03f),
            surfaceContainerHigh = lv(0.06f),
            surfaceContainerHighest = lv(0.09f),
            outline = Color.hsl(hue, (sat * 0.4f).coerceIn(0f, 1f), 0.5f),
            outlineVariant = lv(0.12f)
        )
    }
}

val LOOK_PRESETS: List<Pair<String, Look>> = listOf(
    "Braun" to Look(35f, 0.9f, 0.15f, 0.03f, 72f),
    "Blau" to Look(215f, 0.7f, 0.14f, 0.03f, 45f),
    "Grün" to Look(140f, 0.55f, 0.12f, 0.03f, 85f),
    "Violett" to Look(275f, 0.5f, 0.16f, 0.03f, 330f),
    "Dunkel" to Look(0f, 0f, 0.09f, 0.03f, 190f)
)

/** Hält das aktuelle Farbschema (als Compose-Zustand) und speichert es. */
object LookStore {
    var look by mutableStateOf(Look())
        private set

    fun init(ctx: Context) {
        val p = ctx.getSharedPreferences("look", Context.MODE_PRIVATE)
        val d = Look()
        look = Look(
            p.getFloat("hue", d.hue),
            p.getFloat("sat", d.sat),
            p.getFloat("light", d.light),
            p.getFloat("contrast", d.contrast),
            p.getFloat("accent", d.accentHue)
        )
    }

    fun update(ctx: Context, l: Look) {
        look = l
        ctx.getSharedPreferences("look", Context.MODE_PRIVATE).edit()
            .putFloat("hue", l.hue).putFloat("sat", l.sat).putFloat("light", l.light)
            .putFloat("contrast", l.contrast).putFloat("accent", l.accentHue).apply()
    }
}
