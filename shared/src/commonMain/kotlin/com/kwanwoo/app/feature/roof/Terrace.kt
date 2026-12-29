package com.kwanwoo.app.feature.roof

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kwanwoo.app.core.network.flag
import com.kwanwoo.app.core.network.list
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.number
import com.kwanwoo.app.core.network.obj
import com.kwanwoo.app.core.network.str
import kotlinx.coroutines.delay
import kotlinx.serialization.json.*
import kotlin.math.*

internal expect fun ImageBitmap.jpeg(): ByteArray

internal val palettes = mapOf(
    "skin" to listOf(0xffe1c9, 0xf2bc96, 0xd59a69, 0xa76949, 0x724636),
    "hairColor" to listOf(0x392e38, 0x94583e, 0xefc37d, 0x969aaa, 0xc77987),
    "top" to listOf(0x4baf94, 0xe78b56, 0xf5dfb7, 0x9487c1, 0x344865),
    "bottom" to listOf(0x385978, 0xd4af79, 0x647959, 0x974f6a),
    "shoes" to listOf(0xffedcf, 0xc56150, 0x3e8b89, 0x454954),
)
internal fun JsonObject.paint(part: String): Int = obj("colors").str(part).toIntOrNull()
    ?: palettes.getValue(part).getOrNull(num(part).toInt()) ?: 0
internal fun JsonObject.accessories(): Set<Int> =
    (get("accessories") as? JsonArray)?.mapNotNull { it.jsonPrimitive.intOrNull }?.toSet()
        ?: setOfNotNull(str("accessory").toIntOrNull()?.takeIf { it > 0 })

private val ink = Color(0xff193150)
private val sun = Color(0xffffdc79)
private val mint = Color(0xff9dffe2)
private fun DrawScope.box(color: Color, x: Float, y: Float, w: Float, h: Float, radius: Float = 0f) =
    drawRoundRect(color, Offset(x, y), Size(w, h), CornerRadius(radius))

internal fun DrawScope.avatar(look: JsonObject, feet: Offset, unit: Float, pose: JsonObject? = null, time: Float = 0f) {
    fun tint(part: String) = Color(look.paint(part) or 0xff000000.toInt())
    val gear = look.accessories()
    val hair = tint("hairColor")
    val skin = tint("skin")
    val gesture = pose?.str("gesture")
    val sit = pose?.flag("seated") == true || gesture == "sit"
    val step = if (pose?.flag("walking") == true) sin(time) * .12f else 0f
    val dance = if (gesture == "dance") sin(time) * .18f else 0f
    val facing = sin(pose?.number("angle") ?: 0f)
    val shirt = tint("top")
    translate(feet.x, feet.y) {
        scale(unit, unit, Offset.Zero) {
            drawOval(ink.copy(.23f), Offset(-.56f, -.15f), Size(1.12f, .32f))
            translate(dance, (if (sit) .27f else 0f) - abs(step) * .4f - abs(dance)) {
                if (3 in gear) box(Color(0xffca6a41), -.56f, -1.1f, 1.12f, .66f, .17f)
                for (i in listOf(-1f, 1f)) {
                    val shoe = if (sit) -.28f else step * i
                    box(tint("bottom"), i * .17f - .14f, -.64f, .28f, .57f + shoe, .1f)
                    box(tint("shoes"), i * .18f - .17f, shoe - .17f, .34f, .19f, .08f)
                }
                box(shirt, -.37f, -1.29f, .74f, .81f, .18f)
                when (look.num("top").toInt()) {
                    1 -> for (n in 0..2) box(Color.White.copy(.8f), -.35f, -.93f + n * .16f, .70f, .06f)
                    2, 4 -> box(Color.White.copy(.7f), -.025f, -1.11f, .05f, .58f)
                    3 -> box(ink.copy(.24f), -.22f, -.78f, .44f, .22f, .07f)
                }
                for (i in listOf(-1f, 1f)) {
                    val hand = when {
                        gesture == "wave" && i == 1f -> Offset(.72f + sin(time) * .13f, -1.45f)
                        gesture == "clap" -> Offset(i * (.13f + abs(step + sin(time)) * .18f), -.84f)
                        gesture == "dance" -> Offset(i * .65f, -1.05f + dance * i)
                        else -> Offset(.46f * i, -.60f - i * step)
                    }
                    drawLine(shirt, Offset(.27f * i, -1.06f), hand, .23f, StrokeCap.Round)
                    drawCircle(skin, .128f, hand)
                }
                val style = look.num("hair").toInt()
                if (style == 1) box(hair, -.56f, -1.7f, 1.12f, .78f, .18f)
                if (style == 3) drawCircle(hair, .32f, Offset(-.17f, -2.13f))
                drawCircle(hair, .56f, Offset(0f, -1.62f))
                drawCircle(skin, .48f, Offset(.045f * facing, -1.51f))
                for (k in -2..2) drawCircle(hair, if (style == 2) .21f else .16f, Offset(k * .17f, -1.94f + .032f * k * k))
                for (i in listOf(-1f, 1f)) {
                    val eye = Offset(i * .19f + facing * .09f, -1.49f)
                    drawCircle(ink, .054f, eye)
                    if (2 in gear) drawCircle(ink, .16f, eye, style = Stroke(.033f))
                }
                if (2 in gear) drawLine(ink, Offset(-.07f + facing * .09f, -1.49f), Offset(.07f + facing * .09f, -1.49f), .03f)
                drawArc(ink, 20f, 140f, false, Offset(-.09f, -1.39f), Size(.18f, .13f), style = Stroke(.033f))
                if (1 in gear) {
                    box(Color(0xffed6564), -.52f, -2.21f, 1.04f, .41f, .17f)
                    box(Color(0xffbe4358), -.41f, -1.91f, 1.1f, .12f, .06f)
                }
                if (4 in gear) drawOval(sun, Offset(-.55f, -2.52f), Size(1.1f, .25f), style = Stroke(.08f))
                if (5 in gear) for (k in -1..1) box(sun, k * .2f - .1f, -2.41f + .1f * abs(k), .21f, .39f, .04f)
            }
        }
    }
}

private class TerraceProjection(val width: Float, val height: Float, val map: JsonObject) {
    val halfX = map.number("halfWidth").coerceAtLeast(1f)
    val halfZ = map.number("halfDepth").coerceAtLeast(1f)
    val unit = width * .45f / halfX
    val depth = height * .36f / halfZ
    val origin = Offset(width * .5f, height * .56f)
    fun point(x: Float, z: Float) = origin + Offset(x * unit, z * depth)
    fun point(data: JsonObject) = point(data.number("x"), data.number("z"))
    fun target(tap: Offset) = Offset(((tap.x - origin.x) / unit).coerceIn(-halfX, halfX),
        ((tap.y - origin.y) / depth).coerceIn(-halfZ, halfZ))
}

@Composable
internal fun Terrace(room: RoofRoom, layer: GraphicsLayer, modifier: Modifier) {
    var goal by remember(room) { mutableStateOf<Offset?>(null) }
    val measurer = rememberTextMeasurer()
    val map = room.map
    var clock by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(room) {
        while (true) { delay(66); if (room.players.any { it.flag("walking") || it.str("gesture").isNotBlank() }) clock += .7f }
    }
    LaunchedEffect(goal) {
        val target = goal ?: return@LaunchedEffect
        var stalled = 0
        var previous = Offset.Unspecified
        try {
            while (stalled < 5) {
                val pose = room.mine ?: break
                val position = Offset(pose.number("x"), pose.number("z"))
                val delta = target - position
                val distance = delta.getDistance()
                if (distance < .30f) break
                stalled = if (position == previous) stalled + 1 else 0
                previous = position
                val scale = max(distance, 1.45f)
                room.send("move") { put("dx", delta.x / scale); put("dz", delta.y / scale) }
                delay(230)
            }
            goal = null
        } finally {
            room.send("move") { put("dx", 0); put("dz", 0) }
        }
    }
    Canvas(modifier.clip(RoundedCornerShape(16.dp)).pointerInput(map) {
        detectTapGestures(onTap = { goal = TerraceProjection(size.width.toFloat(), size.height.toFloat(), map).target(it) },
            onLongPress = { goal = null })
    }.drawWithContent { layer.record { this@drawWithContent.drawContent() }; drawLayer(layer) }) {
        val p = TerraceProjection(size.width, size.height, map)
        val u = p.unit
        drawRect(Brush.verticalGradient(listOf(Color(0xff46598f), Color(0xfff9a39b), Color(0xfff8cd92))))
        drawCircle(sun, u * 1.7f, Offset(size.width * .76f, size.height * .16f))
        for (i in 0..17) {
            val left = i * size.width / 18
            val top = size.height * (.065f + (i * 7 % 9) * .017f)
            box(if (i % 2 == 0) ink else Color(0xff35466e), left, top, size.width / 17, size.height)
            for (k in 0..2) box(sun.copy(.64f), left + u * .2f, top + (k + 1) * u * .35f, u * .25f, u * .14f)
        }
        val corner = p.point(-p.halfX, -p.halfZ)
        val floor = Size(p.unit * p.halfX * 2, p.depth * p.halfZ * 2)
        drawRoundRect(Color(0xffac796a), corner + Offset(-.3f * u, .65f * u), Size(floor.width + .6f * u, floor.height), CornerRadius(.45f * u))
        drawRoundRect(Color(0xfff3cda6), corner - Offset(.3f * u, .3f * u), Size(floor.width + .6f * u, floor.height + .6f * u), CornerRadius(.5f * u))
        drawRect(Color(0xffffecd0), corner, floor)
        for (x in 0..p.halfX.toInt()) for (z in 0..p.halfZ.toInt()) if ((x + z) % 2 == 0) {
            drawRect(Color(0xfffbe2bd), p.point(2f * x - p.halfX, 2f * z - p.halfZ),
                Size(min(2f, (p.halfX - x) * 2) * u, min(2f, (p.halfZ - z) * 2) * p.depth))
        }
        val lift = p.point(map.obj("lift"))
        box(ink, lift.x - 2*u, lift.y - 2.2f*u, 4*u, 3.4f*u, u*.3f)
        for (i in -1..0) box(Color(0xff7893a8), lift.x + i * 1.65f*u, lift.y - 1.5f*u, 1.58f*u, 2.7f*u)
        box(mint, lift.x - .5f*u, lift.y - 2*u, u, .25f*u)
        val mirror = p.point(map.obj("mirror"))
        box(Color(0xffbb7871), mirror.x-u, mirror.y-2.4f*u, 2*u, 2.8f*u, .6f*u)
        box(mint, mirror.x-.83f*u, mirror.y-2.2f*u, 1.66f*u, 2.35f*u, .5f*u)
        for (bench in map.list("benches")) {
            val at = p.point(bench)
            box(ink, at.x-1.45f*u, at.y-.55f*u, 2.9f*u, 1.25f*u, .16f*u)
            for (k in -1..0) box(Color(0xffd98650), at.x-1.45f*u, at.y+k*.54f*u, 2.9f*u, .46f*u, .08f*u)
        }
        map.list("pads").forEachIndexed { i, pad ->
            val at = p.point(pad)
            val hot = room.lights.num("lit") == i.toLong()
            if (hot) drawCircle(sun.copy(.62f), u*1.43f, at)
            val color = listOf(0xff69be96, 0xffdc6965, 0xff739fcd, 0xff9987db)
            box(if (hot) Color.White else Color(color[i % 4]), at.x-u*.88f, at.y-p.depth*.88f, 1.76f*u, 1.76f*p.depth, .27f*u)
            drawCircle(if (hot) sun else Color.White.copy(.4f), .4f*u, at)
        }
        for (pot in map.list("planters")) {
            val at = p.point(pot)
            val r = u * pot.number("size")
            drawCircle(Color(0xff9c5944), r*.68f, at)
            if (pot.flag("tree")) drawLine(Color(0xff864b32), at, at - Offset(0f, r*1.4f), .32f*r)
            val crown = at - Offset(0f, r * if (pot.flag("tree")) 1.5f else .43f)
            drawCircle(Color(0xff237f74), r*.85f, crown)
            drawCircle(Color(0xff5fb579), r*.63f, crown - Offset(.16f*r, .28f*r))
        }
        goal?.let { drawCircle(ink.copy(.52f), .36f*u, p.point(it.x, it.y), style = Stroke(.10f*u)) }
        room.players.sortedBy { it.number("z") }.forEach { player ->
            val at = p.point(player)
            val mine = player.str("id") == room.self
            if (mine) drawOval(Color(0xff288677), at - Offset(u*.79f, u*.34f), Size(u*1.58f, .68f*u), style = Stroke(.11f*u))
            avatar(player.obj("look"), at, u * 1.08f, player, clock)
            val label = (if (player.str("voiceId").isNotBlank()) "● " else "") + player.str("name").take(10)
            val text = measurer.measure(label, TextStyle(color = if (mine) ink else Color.White, fontSize = 10.sp), maxLines = 1)
            val left = (at.x - text.size.width/2).coerceIn(0f, max(0f, size.width-text.size.width))
            val top = max(0f, at.y - u*2.98f - text.size.height)
            box(if (mine) mint else ink.copy(.84f), left-3.dp.toPx(), top, text.size.width+6.dp.toPx(), text.size.height.toFloat(), 5.dp.toPx())
            drawText(text, topLeft = Offset(left, top))
        }
    }
}
