package software.ralf.storymile.playback

import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.SnapshotMutationPolicy
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.painter.Painter
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlinx.coroutines.flow.collectLatest

internal class PlaybackIconPainter(initial: Glyph) : Painter() {
  override val intrinsicSize = Size.Unspecified
  private val path = Path()
  private var target = initial
  private var vertices by mutableStateOf(initial.vertices, VertexPolicy)

  suspend fun animateTo(glyph: Glyph) {
    if (glyph != target) {
      // A tap or a player event can interrupt either a morph or a swell.
      val start = vertices
      val duration =
        when {
          glyph == Glyph.Boat -> 440
          target == Glyph.Boat -> 580
          else -> 250
        }
      val easing =
        if (glyph == Glyph.Boat || target == Glyph.Boat) boatSpring else FastOutSlowInEasing
      target = glyph
      animate(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = tween(durationMillis = duration, easing = easing),
      ) { fraction, _ ->
        vertices =
          if (fraction <= 1f) {
            interpolate(start = start, end = glyph.vertices, fraction = fraction)
          } else {
            glyph.recoil(fraction - 1f)
          }
      }
      vertices = glyph.vertices
    }
    if (glyph == Glyph.Boat) {
      val motionScale = coroutineContext[MotionDurationScale]
      snapshotFlow { motionScale == null || motionScale.scaleFactor > 0f }
        .collectLatest { motionEnabled ->
          if (motionEnabled) {
            animate(
              initialValue = 0f,
              targetValue = 1f,
              animationSpec =
                infiniteRepeatable(animation = tween(durationMillis = 1120, easing = LinearEasing)),
            ) { phase, _ ->
              vertices = boatAt(phase)
            }
          } else {
            vertices = restingBoat
          }
        }
    }
  }

  override fun DrawScope.onDraw() {
    path.reset()
    val points = vertices
    for (i in points.indices) {
      val point = Offset(points[i])
      if (i % 8 == 0) {
        path.moveTo(x = point.x, y = point.y)
      } else {
        path.lineTo(x = point.x, y = point.y)
      }
      if (i % 8 == 7) {
        path.close()
      }
    }
    scale(scaleX = size.width / 24f, scaleY = size.height / 24f, pivot = Offset.Zero) {
      drawPath(path = path, color = Color.Black)
    }
  }

  private companion object {
    val Glyph.vertices: LongArray
      get() =
        when (this) {
          Glyph.Play -> play
          Glyph.Pause -> pause
          Glyph.Boat -> restingBoat
        }

    val seamTop = Offset(x = 12f, y = 5f + 7f * 4f / 11f)
    val seamBottom = Offset(x = 12f, y = 24f - seamTop.y)
    val tip = Offset(x = 19f, y = 12f)
    val play =
      half(listOf(Offset(x = 8f, y = 5f), seamTop, seamBottom, Offset(x = 8f, y = 19f))) +
        half(listOf(seamTop, tip, tip, seamBottom))
    val pause =
      half(
        listOf(
          Offset(x = 6f, y = 5f),
          Offset(x = 10f, y = 5f),
          Offset(x = 10f, y = 19f),
          Offset(x = 6f, y = 19f),
        ),
      ) +
        half(
          listOf(
            Offset(x = 14f, y = 5f),
            Offset(x = 18f, y = 5f),
            Offset(x = 18f, y = 19f),
            Offset(x = 14f, y = 19f),
          ),
        )

    // Port and starboard share the peak, fold, and keel. Draw both halves in the same tint.
    val peak = Offset(x = 12f, y = 6.3f)
    val fold = Offset(x = 12f, y = 12.8f)
    val keel = Offset(x = 12f, y = 16.9f)
    val hull =
      listOf(
        Offset(x = 2.5f, y = 8.9f),
        Offset(x = 9.2f, y = 10.4f),
        peak,
        fold,
        keel,
        Offset(x = 9.3f, y = 16.35f),
        Offset(x = 6.6f, y = 15.8f),
        Offset(x = 4.55f, y = 12.35f),
        peak,
        Offset(x = 14.8f, y = 10.4f),
        Offset(x = 21.5f, y = 8.9f),
        Offset(x = 19.45f, y = 12.35f),
        Offset(x = 17.4f, y = 15.8f),
        Offset(x = 14.7f, y = 16.35f),
        keel,
        fold,
      )
    val restingBoat = boatAt(0f)

    // Damped spring response with an endpoint correction to settle before the next motion.
    val boatSpring = Easing { t ->
      val decay = 5.2f
      val frequency = 5.9f
      fun residual(time: Float) =
        exp(-decay * time) * (cos(frequency * time) + decay / frequency * sin(frequency * time))
      val endVelocity = exp(-decay) * (frequency + decay * decay / frequency) * sin(frequency)
      1f - residual(t) + residual(1f) * t * t * (3f - 2f * t) - endVelocity * t * t * (t - 1f)
    }

    // Subdivide each Material edge so all three glyphs have eight vertices per half.
    fun half(corners: List<Offset>) =
      vertices(corners.size * 2) { i ->
        val point = corners[i / 2]
        if (i % 2 == 0) {
          point
        } else {
          lerp(start = point, stop = corners[(i / 2 + 1) % corners.size], fraction = 0.5f)
        }
      }

    // One packed array per frame avoids boxing each Offset. An interrupted morph keeps its start.
    inline fun vertices(size: Int, point: (Int) -> Offset) =
      LongArray(size) { point(it).packedValue }

    fun interpolate(start: LongArray, end: LongArray, fraction: Float) =
      vertices(start.size) { i ->
        lerp(start = Offset(start[i]), stop = Offset(end[i]), fraction = fraction)
      }

    fun boatAt(phase: Float): LongArray {
      val wave = 2f * PI.toFloat() * phase
      val lift = (1f - cos(wave)) / 2f
      val drift = sin(wave) * lift
      val pitch = (-6f + 13f * lift + 5f * drift) * PI.toFloat() / 180f
      val c = cos(pitch)
      val s = sin(pitch)
      return vertices(hull.size) { i ->
        val point = hull[i]
        val x = point.x - 12f + if (point == peak) 0.5f * drift else 0f
        val y = point.y - 12f
        Offset(x = 12f + x * c - y * s + 1.4f * drift, y = 12.95f + x * s + y * c - 2.15f * lift)
      }
    }

    fun Glyph.recoil(overshoot: Float): LongArray {
      val rebound = overshoot * 0.5f
      return when (this) {
        Glyph.Boat ->
          interpolate(start = restingBoat, end = boatAt(overshoot * 1.05f), fraction = 0.5f)
        Glyph.Pause ->
          vertices(pause.size) { i ->
            val point = Offset(pause[i])
            Offset(x = point.x, y = point.y + if (i < 8) -8f * rebound else 8f * rebound)
          }
        Glyph.Play ->
          vertices(play.size) { i ->
            val point = Offset(play[i])
            Offset(
              x = 12f + (point.x - 12f) * (1f + 1.1f * rebound),
              y = 12f + (point.y - 12f) * (1f - 0.45f * rebound),
            )
          }
      }
    }
  }

  // LongArray uses reference equality. Keep the same draw invalidations as a list of offsets.
  private object VertexPolicy : SnapshotMutationPolicy<LongArray> {
    override fun equivalent(a: LongArray, b: LongArray): Boolean = a.contentEquals(b)
  }

  enum class Glyph {
    Play,
    Pause,
    Boat,
  }
}
