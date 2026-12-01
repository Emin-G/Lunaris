package studio.arite.lunaris.ui.home

import android.text.format.DateFormat
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import studio.arite.lunaris.R
import studio.arite.lunaris.settings.ClockStyle
import studio.arite.lunaris.ui.theme.Lunaris
import java.text.DateFormatSymbols
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos

/** The home-screen clock: the time, the date, and tonight's moon, in one of three styles. */
@Composable
fun Clock(style: ClockStyle, hours24: Boolean?, showMoon: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1000 - value % 1000)
        }
    }
    val h24 = hours24 ?: DateFormat.is24HourFormat(context)
    val date = Date(now)
    val time = SimpleDateFormat(if (h24) "HH:mm" else "h:mm", locale).format(date)
    val hour = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)
    val amPm = DateFormatSymbols.getInstance(locale).amPmStrings[if (hour < 12) 0 else 1]
    val day = SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "MMMMdEEEE"), locale).format(date)
    val weekday = SimpleDateFormat("EEEE", locale).format(date)
    val monthDay = SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "MMMMd"), locale).format(date)
    val secondary = Lunaris.colors.textSecondary
    val dateStyle = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Medium)

    @Composable
    fun Moon(size: Int = 18) {
        val phase = MoonPhase.at(now)
        MoonIcon(phase.fraction, Modifier.size((size - 2).dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(phase.name), style = dateStyle.copy(fontSize = size.sp), color = secondary)
    }

    when (style) {
        ClockStyle.Bold, ClockStyle.Light -> Column(modifier) {
            val light = style == ClockStyle.Light
            if (light) Text(day, Modifier.padding(bottom = 2.dp), style = dateStyle, color = secondary)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    time,
                    style = TextStyle(
                        fontSize = if (light) 112.sp else 100.sp,
                        fontWeight = if (light) FontWeight.ExtraLight else FontWeight.SemiBold,
                        letterSpacing = (-0.05).em,
                        lineHeight = if (light) 112.sp else 100.sp,
                    ),
                    color = Color.White,
                )
                if (!h24) {
                    Text(
                        amPm,
                        modifier = Modifier.padding(start = 12.dp, bottom = 14.dp),
                        style = TextStyle(fontSize = 20.sp, fontWeight = if (light) FontWeight.Normal else FontWeight.SemiBold),
                        color = Color(0x94E1E8FF),
                    )
                }
            }
            Row(Modifier.padding(top = if (light) 8.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!light) Text(day, style = dateStyle, color = secondary)
                if (showMoon) {
                    if (!light) Text("·", Modifier.padding(horizontal = 10.dp), color = secondary.copy(alpha = 0.45f), fontSize = 18.sp)
                    Moon()
                }
            }
        }
        ClockStyle.Wide -> Row(modifier, verticalAlignment = Alignment.CenterVertically) {
            Text(time, style = TextStyle(fontSize = 78.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.045).em, lineHeight = 78.sp), color = Color.White)
            Box(Modifier.padding(horizontal = 24.dp).width(1.dp).height(60.dp).background(Color(0x3DFFFFFF)))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(weekday, style = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold), color = Color.White)
                Text(if (h24) monthDay else "$monthDay · $amPm", style = TextStyle(fontSize = 16.sp), color = secondary)
                if (showMoon) Row(verticalAlignment = Alignment.CenterVertically) { Moon(14) }
            }
        }
    }
}

/** Draws the lit part of the moon for a point in its cycle (0 new, 0.5 full). */
@Composable
fun MoonIcon(fraction: Float, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val r = size.minDimension / 2 * 0.875f
        val c = Offset(size.width / 2, size.height / 2)
        drawCircle(Color(0x24FFFFFF), r, c)
        val rx = abs(cos(2 * PI * fraction)).toFloat() * r
        val waxing = fraction < 0.5f
        val crescent = fraction < 0.25f || fraction > 0.75f
        val lit = Path().apply {
            moveTo(c.x, c.y - r)
            arcTo(Rect(c, r), -90f, if (waxing) 180f else -180f, false)
            val terminator = Rect(c.x - rx, c.y - r, c.x + rx, c.y + r)
            val outward = if (waxing) !crescent else crescent
            arcTo(terminator, 90f, if (outward) 180f else -180f, false)
            close()
        }
        drawPath(lit, Color(0xFFEEF2FF))
    }
}

object MoonPhase {
    class Phase(val fraction: Float, @StringRes val name: Int)

    private const val SYNODIC_DAYS = 29.530588853
    /** A known new moon: 2000-01-06 18:14 UTC. */
    private const val EPOCH = 947_182_440_000L

    private val names = listOf(
        0.03f to R.string.moon_new, 0.22f to R.string.moon_waxing_crescent, 0.28f to R.string.moon_first_quarter,
        0.47f to R.string.moon_waxing_gibbous, 0.53f to R.string.moon_full, 0.72f to R.string.moon_waning_gibbous,
        0.78f to R.string.moon_last_quarter, 0.97f to R.string.moon_waning_crescent, 1f to R.string.moon_new,
    )

    fun at(millis: Long): Phase {
        var p = ((millis - EPOCH) / 86_400_000.0 / SYNODIC_DAYS % 1).toFloat()
        if (p < 0) p += 1
        return Phase(p, names.first { p < it.first }.second)
    }
}
