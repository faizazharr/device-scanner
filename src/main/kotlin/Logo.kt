import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.use
import org.jetbrains.skia.EncodedImageFormat
import java.io.File

/** App logo: a phone under a magnifying glass with a check mark, on a blue-teal tile. */
fun DrawScope.drawLogo() {
    val s = size.minDimension
    fun o(x: Float, y: Float) = Offset(x * s, y * s)
    drawRoundRect(
        Brush.linearGradient(listOf(Color(0xFF2F7BFF), Color(0xFF19C2A0)), o(0f, 0f), o(1f, 1f)),
        size = Size(s, s), cornerRadius = CornerRadius(s * 0.22f),
    )
    val white = Color.White
    // Phone body and speaker slot.
    drawRoundRect(white, topLeft = o(0.26f, 0.16f), size = Size(s * 0.36f, s * 0.62f), cornerRadius = CornerRadius(s * 0.07f), style = Stroke(s * 0.05f))
    drawLine(white, o(0.39f, 0.25f), o(0.49f, 0.25f), strokeWidth = s * 0.035f, cap = StrokeCap.Round)
    // Magnifier lens with a dark fill so it reads on top of the phone, plus handle.
    drawLine(white, o(0.73f, 0.73f), o(0.86f, 0.86f), strokeWidth = s * 0.08f, cap = StrokeCap.Round)
    drawCircle(Color(0xFF0F141B), radius = s * 0.18f, center = o(0.62f, 0.62f))
    drawCircle(white, radius = s * 0.18f, center = o(0.62f, 0.62f), style = Stroke(s * 0.05f))
    val check = Path().apply { moveTo(0.545f * s, 0.625f * s); lineTo(0.605f * s, 0.685f * s); lineTo(0.70f * s, 0.565f * s) }
    drawPath(check, Color(0xFF3DD68C), style = Stroke(s * 0.05f, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

object LogoPainter : Painter() {
    override val intrinsicSize = Size(512f, 512f)
    override fun DrawScope.onDraw() = drawLogo()
}

/** `./gradlew exportIcon`: renders the logo to PNG for the Dock and to .icns for the packaged app. */
fun main() {
    val png = ImageComposeScene(1024, 1024).use { scene ->
        // macOS icon grid: the tile sits inside a ~10% transparent margin (scene density is 1, so dp = px).
        scene.setContent { Canvas(Modifier.fillMaxSize().padding(100.dp)) { drawLogo() } }
        scene.render().encodeToData(EncodedImageFormat.PNG)!!.bytes
    }
    File("src/main/resources").mkdirs()
    File("src/main/resources/icon.png").writeBytes(png)
    val set = File("build/icon.iconset").apply { deleteRecursively(); mkdirs() }
    for (px in listOf(16, 32, 64, 128, 256, 512, 1024)) {
        fun sips(size: Int, name: String) = ProcessBuilder("sips", "-z", "$size", "$size", "src/main/resources/icon.png", "--out", "${set.path}/$name").inheritIO().start().waitFor()
        if (px <= 512) sips(px, "icon_${px}x$px.png")
        if (px >= 32) sips(px, "icon_${px / 2}x${px / 2}@2x.png")
    }
    File("packaging").mkdirs()
    ProcessBuilder("iconutil", "-c", "icns", set.path, "-o", "packaging/icon.icns").inheritIO().start().waitFor()
    println("icon.png dan packaging/icon.icns dibuat")
}
