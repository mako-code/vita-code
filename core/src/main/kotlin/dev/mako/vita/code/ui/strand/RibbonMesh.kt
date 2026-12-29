package dev.mako.vita.code.ui.strand

import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.Mesh
import android.graphics.MeshSpecification
import android.graphics.MeshSpecification.Attribute
import android.graphics.MeshSpecification.Varying
import android.graphics.Paint
import android.graphics.RectF
import android.util.Log
import androidx.annotation.RequiresApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The stream worked out where it is drawn: the grid never changes, and a frame only sends what the wave measures.
 *
 * All waves share one mesh. From Android 15 on every drawing takes a copy of the values as they are then. Before, the
 * renderer read the mesh itself, ended the app when a value changed under it, and loaded the grid anew for every frame.
 */
@RequiresApi(35)
internal object RibbonMesh {
    private const val Columns = Ribbon.Columns

    // A stationary Home page otherwise uses an identity transform. Its first
    // movement can compile a second mesh pipeline on the render thread. Keep
    // both draws translated by moving the local origin one repeating texture
    // tile across. The vertex shader compensates, including in mirrored layouts.
    internal const val OriginX = Ribbon.GrainSide * 1f

    /** Numbers of a corner: its part (0 the body, 1 a thread, 2 a particle, 3 a blurred one), then what [Points] reads for it. */
    internal const val Floats = 12

    /** Null on a phone whose renderer does not take the shader. */
    private val mesh: Mesh? by lazy { runCatching(::make).onFailure { Log.w("Wave", "drawn without the renderer's help", it) }.getOrNull() }

    fun warm() { mesh }

    /** False if it cannot draw here. */
    fun draw(canvas: Canvas, pose: WavePose, stage: StrandStage, course: Course, count: Int, paint: Paint): Boolean {
        val mesh = mesh ?: return false
        values(pose, stage, course, count, mesh::setFloatUniform)
        mesh.setFloatUniform("heads", course.heads)
        mesh.setFloatUniform("dyes", pose.dyes)
        val saved = canvas.save()
        try {
            canvas.translate(OriginX, 0f)
            canvas.drawMesh(mesh, BlendMode.MODULATE, paint)
        } finally {
            canvas.restoreToCount(saved)
        }
        return true
    }

    internal inline fun values(pose: WavePose, stage: StrandStage, course: Course, count: Int, set: (String, Float, Float, Float, Float) -> Unit) {
        set("size", stage.width, stage.height, stage.dp, course.unit)
        set("shape", course.energy, pose.high, pose.wide, course.low)
        set("moment", course.turn, course.stream, course.slow, course.lively)
        set("call", course.call, pose.callAt, course.sun, course.other)
        set("touch", pose.touch, pose.touchAt, pose.touchCalls, course.threads)
        set("run", pose.run, pose.runAt, if (stage.dark) 1f else 0f, if (stage.mirrored) 1f else 0f)
        set("rest", count.toFloat(), course.long, pose.surging.toFloat(), 0f)
    }

    /** Every corner in the order of [Ribbon.build]. A thread has only its two edges here, since its light is worked out between them. */
    internal fun corners(put: (FloatArray) -> Unit) {
        val corner = FloatArray(Floats)
        fun emit(kind: Float, u: Float, v: Float, side: Float) {
            corner[0] = kind
            corner[1] = u
            corner[2] = v
            corner[3] = side
            put(corner)
        }
        for (column in 0 until Columns) for (row in Ribbon.Rows.indices) {
            corner[4] = Ribbon.Fades[row]
            emit(0f, column / (Columns - 1f), Ribbon.Rows[row], Ribbon.Ends[row])
        }
        // All corners of a thread or particle carry the same last two attributes.
        for (thread in 0 until Threads.Many) {
            val start = thread * Threads.Numbers
            Threads.of.copyInto(corner, 4, start, start + Threads.Numbers)
            for (column in 0 until Columns) for (side in Sides) emit(1f, column / (Columns - 1f), thread.toFloat(), side)
        }
        corner.fill(0f, 4 + Ribbon.Numbers)
        for (i in 0 until Ribbon.Room) {
            val start = i * Ribbon.Numbers
            Ribbon.Seeds.copyInto(corner, 4, start, start + Ribbon.Numbers)
            for (x in Sides) for (y in Sides) emit(if (i < Ribbon.Blurs) 3f else 2f, i.toFloat(), x, y)
        }
    }

    private val Sides = floatArrayOf(-1f, 1f)

    private fun make(): Mesh {
        val body = Ribbon.Rows.size
        val count = Columns * (body + 2 * Threads.Many) + Ribbon.Room * 4
        val points = ByteBuffer.allocateDirect(count * Floats * 4).order(ByteOrder.nativeOrder())
        val floats = points.asFloatBuffer()
        corners { floats.put(it) }
        val indices = (Columns - 1) * 6 * (body - 1 + Threads.Many) + Ribbon.Room * 6
        val order = ByteBuffer.allocateDirect(indices * 2).order(ByteOrder.nativeOrder()).asShortBuffer()
        var first = 0
        fun square(a: Int, b: Int) {
            order.put(a.toShort()).put((a + 1).toShort()).put(b.toShort())
            order.put((a + 1).toShort()).put((b + 1).toShort()).put(b.toShort())
        }
        fun grid(rows: Int) {
            for (column in 0 until Columns - 1) for (row in 0 until rows - 1) (first + column * rows + row).let { square(it, it + rows) }
            first += Columns * rows
        }
        grid(body)
        repeat(Threads.Many) { grid(2) }
        repeat(Ribbon.Room) { square(first, first + 2); first += 4 }
        order.rewind()
        // It reaches beyond every screen, so nothing of it is left out.
        return Mesh(shape(), Mesh.TRIANGLES, points, count, order, RectF(-4_000f - OriginX, -4_000f, 8_000f - OriginX, 8_000f))
    }

    internal fun shape(): MeshSpecification = MeshSpecification.make(
        arrayOf(Attribute(MeshSpecification.TYPE_FLOAT4, 0, "a"), Attribute(MeshSpecification.TYPE_FLOAT4, 16, "b"), Attribute(MeshSpecification.TYPE_FLOAT4, 32, "c")),
        Floats * 4,
        arrayOf(Varying(MeshSpecification.TYPE_FLOAT4, "shade"), Varying(MeshSpecification.TYPE_FLOAT3, "spot")),
        Points, Light, ColorSpace.get(ColorSpace.Named.SRGB), MeshSpecification.ALPHA_TYPE_PREMULTIPLIED,
    )

    /** [Course] and [Ribbon.build] in the words of the renderer, one corner at a time. RibbonMeshTest holds the two together. */
    internal const val Points = """
        uniform float4 size;
        uniform float4 shape;
        uniform float4 moment;
        uniform float4 call;
        uniform float4 touch;
        uniform float4 run;
        uniform float4 rest;
        uniform float3 heads[6];
        uniform float3 dyes[9];

        float bell(float x) { return exp(-x * x); }
        float soft(float v) { float t = clamp(v, 0.0, 1.0); return t * t * (3.0 - 2.0 * t); }
        float full(float x) { return 1.0 - 1.0 / (1.0 + x * (1.0 + x * (0.5 + x * 0.1667))); }
        float left(float x) { return (1.0 + x * (0.5 + x * 0.1667)) / (1.0 + x * (1.0 + x * (0.5 + x * 0.1667))); }
        float wave(float rounds) { return sin(fract(rounds) * 6.2831853); }

        ${Hills.Shader}

        float flow() { return moment.y * 1024.0; }
        float time() { return moment.x * 6400.0; }
        float called(float u) { return call.x * bell((u - call.y) / 0.16); }
        float touched(float u) { return touch.x * bell((u - touch.y) / 0.13); }
        float2 steps(float u) {
            if (rest.z == 0.0) { return float2(0.0); }
            float light = 0.0; float swell = 0.0;
            for (int i = 0; i < 6; i++) {
                float d = u - heads[i].x;
                light += heads[i].y * bell(d / (d > 0.0 ? 0.17 : 0.36));
                swell += heads[i].z * bell((d + 0.04) / (d > -0.04 ? 0.17 : 0.27));
            }
            return float2(min(light, 1.0), min(swell, 1.4));
        }
        float2 axis(float u, float heave) {
            float w = u * rest.y; float e = shape.x;
            float2 gentle = hills(w * 1.22 - flow(), time() * 0.12);
            float2 quick = hills(w * 2.8 + 7.0 - flow() * 1.75, time() * 0.19 + 3.0);
            float rise = (0.45 + 0.75 * e) * shape.y;
            float up = (0.35 * gentle.x + 0.115 * quick.x + moment.z) * rise + 0.045 * heave + 0.1 * called(u) + 0.085 * touched(u);
            float held = up < 0.0 ? 1.0 / (1.0 - 3.4 * up) : 1.0 / (1.0 + 0.7 * up);
            return float2(0.485 + 0.04 * (1.0 - e) * (1.0 - shape.w) + 0.03 * shape.w - up * held, -(0.427 * gentle.y + 0.322 * quick.y) * rest.y * rise * held * held) * size.y;
        }
        float opened(float u, float heave) { return soft(0.5 + 1.15 * hills(u * rest.y * 1.7 + 31.0 - flow() * 1.25, time() * 0.14).x + 0.22 * heave); }
        float rounds(float open) { return (4.5 + 5.0 * shape.w + 27.0 * open) * (0.55 + 0.55 * shape.x) * shape.z * size.w; }
        float sheen(float u, float light) {
            float d = u - run.y;
            return bell((u - call.z) / 0.25) + 0.55 * bell((u - call.w) / 0.15) + 0.16 * light + 0.8 * run.x * bell(d / (d > 0.0 ? 0.12 : 0.28));
        }
        float sides(float u) {
            float a = 0.3 + 0.7 * soft(u / 0.18) * soft((1.0 - u) / 0.14);
            return a + (soft(u / 0.16) * soft((1.0 - u) / 0.16) - a) * shape.w;
        }
        float3 tone(float along, float calls, float lights, float white) {
            float3 c = dyes[0];
            for (int i = 0; i < 6; i++) { c = mix(c, dyes[i + 1], clamp(clamp(along, 0.0, 1.0) * 6.0 - float(i), 0.0, 1.0)); }
            c = mix(c, dyes[7], lights * (1.0 - touch.z) * 0.45);
            c = mix(c, dyes[8], max(min(calls, 1.0), lights * touch.z * 0.9));
            return mix(c, dyes[7], white);
        }
        float near(float u) { return 0.1 + 0.9 * soft((u - 0.16) / 0.72); }
        float words(float y) { float p = y / size.y; return 1.0 - (0.82 * soft((p - 0.53) / 0.15) + 0.18 * soft((p - 0.68) / 0.3)) * (1.0 - shape.w); }
        float clear(float y) { return 1.0 - soft((y / size.y - 0.52) / 0.15) * (1.0 - shape.w); }
        float veil(float y) { return mix(words(y), clear(y), 0.45); }
        float4 lit(float3 c, float q) {
            if (run.z < 0.5) { float a = full(q * 1.15); return float4(c * a, a); }
            float3 l = float3(full(c.x * q * 1.25), full(c.y * q * 1.25), full(c.z * q * 1.25));
            return float4(l, max(l.x, max(l.y, l.z)));
        }

        Varyings main(const Attributes at) {
            Varyings v;
            float kind = at.a.x;
            float2 p = float2(0.0);
            v.spot = float3(0.0);
            v.shade = float4(0.0);
            // A short header uses fewer threads. Collapse invisible strips before
            // calculating their curves or shading any of their pixels.
            if (kind < 0.5 || (kind < 1.5 && at.a.z < touch.w)) {
                float u = at.a.y;
                float2 going = steps(u);
                float2 line = axis(u, going.y);
                float open = opened(u, going.y);
                float round = rounds(open);
                float lights = sheen(u, going.x);
                float calls = called(u);
                float finger = touched(u);
                float bright = sides(u) * moment.w;
                float broad = round / size.w;
                if (kind < 0.5) {
                    float wide = sqrt(broad * broad * 1.1 + 30.0);
                    float away = at.a.z * wide + at.a.w;
                    p.y = line.x + away * size.w;
                    float q = at.b.x * (0.27 * exp(-away * away / (wide * wide)) * (1.25 - 0.5 * open) + 0.065 * exp(-abs(away) / 34.0))
                        * (0.35 + 0.8 * lights + 0.6 * calls + 0.5 * finger) * bright * veil(p.y);
                    v.shade = lit(tone(near(u), calls, finger, 0.0), q);
                } else {
                    float n = at.a.z;
                    float cord = mod(n, 4.0);
                    float w = u * rest.y;
                    float2 bend = hills(w * 1.25 + cord * 7.1 - flow(), time() * 0.15 + cord * 2.3);
                    float2 own = hills(w * 1.9 + n * 3.1 - flow(), time() * 0.19 + n * 1.3);
                    float turn = at.b.x - fract(moment.y * at.b.z) * 6.2831853 + w * at.b.y + 2.3 * bend.x + 0.8 * own.x;
                    float z = sin(turn);
                    float turned = -z * (at.b.y + 2.875 * bend.y + 1.52 * own.y) * rest.y;
                    float away = at.c.w == 0.0 ? 0.0 : max(0.0, hills(w * 1.15 + n * 5.3 - flow() * 1.125, time() * 0.13 + n * 1.7).x * 2.3 - 0.42);
                    float y = line.x + cos(turn) * round * at.b.w + away * at.c.w * 44.0 * (0.6 + 0.5 * shape.x) * size.w * (1.0 - 0.5 * shape.w);
                    float steep = (line.y + turned * round * at.b.w) / size.x;
                    float front = 0.5 + 0.5 * z;
                    float fine = (1.8 - 1.2 * front + 0.5 * away) * size.z * (1.0 - 0.2 * shape.w);
                    float seen = max(fine, 1.1);
                    float some = clamp(0.5 + 1.15 * hills(w * at.c.x + n * 7.3 - moment.y * at.c.y, time() * 0.21 + n).x, 0.0, 1.0);
                    float runs = 2.1 * some * some * (0.8 + 0.2 * some);
                    float light = (0.13 + runs * (1.0 + 0.25 * going.x) + 0.08 * going.x) * (0.15 + 0.85 * front * front) * (0.42 + 0.85 * lights + 0.8 * calls + 0.6 * finger) * (1.0 - 0.35 * min(away, 1.0));
                    float loose = mix(soft(round / (14.0 * size.z)), 1.0, min(away, 1.0));
                    float q = 0.52 * (0.55 + 0.45 * loose) * light * clamp(touch.w - n, 0.0, 1.0) * bright * veil(y) * fine / seen;
                    v.shade = lit(tone(0.1 + 0.55 * u + at.c.z + 0.1 * z, calls, finger, min((0.34 * front * runs * lights + 0.05 * going.x * front) * (0.35 + 0.65 * loose), 0.7)), q);
                    if (run.z > 0.5) {
                        float much = 0.54 * (0.55 + 0.85 * lights + 0.8 * calls) * moment.w * touch.w * size.z / (9.0 * size.w + round);
                        float3 c = tone(near(u), calls, finger, 0.0) * much;
                        float3 l = v.shade.xyz * mix(float3(1.0), float3(left(c.x), left(c.y), left(c.z)), 1.0 - min(away, 1.0));
                        v.shade = float4(l, max(l.x, max(l.y, l.z)));
                    }
                    p.y = y + at.a.w * seen * 3.3 * sqrt(1.0 + steep * steep);
                    v.spot = float3(at.a.w, 0.0, 1.0);
                }
                p.x = u * size.x;
            } else if (kind > 1.5 && at.a.y < rest.x) {
                float s0 = at.b.x; float s1 = at.b.y; float s2 = at.b.z; float s3 = at.b.w; float s4 = at.c.x; float s5 = at.c.y;
                bool blurred = kind > 2.5;
                float t = moment.x;
                float u = fract(s0 + moment.y * floor((0.05 + 0.16 * s4) * 1024.0)) * 1.12 - 0.06;
                float ends = soft((u + 0.06) / 0.14) * soft((1.06 - u) / 0.14);
                float drawn = touch.x * bell((u - touch.y) / 0.2);
                u += (touch.y - u) * 0.42 * drawn;
                float calls = call.x * bell((u - call.y) / 0.2);
                u += (call.y - u) * 0.3 * calls;
                float place = clamp(u, 0.0, 1.0);
                float2 going = steps(place);
                float round = rounds(opened(place, going.y));
                float shimmer = 0.45 + 0.4 * wave(t * floor((0.6 + 1.9 * s4) * 1018.5916) + s0 * 8.0);
                float glint = s4 < 0.7 ? 0.0 : pow(0.5 + 0.5 * wave(t * floor((0.4 + 1.1 * s5) * 1018.5916) + s3 * 9.5), 26.0);
                bool free = s2 < 0.5;
                float life = fract(s3 + t * floor((0.028 + 0.05 * s4) * 6400.0));
                float born = free ? soft(life / 0.14) * (1.0 - soft((life - 0.32) / 0.68)) : 1.0;
                float x = u * 4.0 + s3 * 3.0 - flow() * 1.375;
                float up = time() * 0.23 + s2 * 4.0;
                float rises = hills(x + 17.0, up).x;
                float y = axis(place, going.y).x + (free ? size.w * (22.0 * rises - (1.0 + 46.0 * life * sqrt(life) * (0.2 + 0.8 * s5)) * (0.45 + 0.6 * shape.x) - 15.0 * going.y * s5 * s5) - round * 0.6
                    : round * 1.43 * (s4 + s5 + s1 - 1.5) + size.w * (13.0 * rises - 8.0 * going.y * s5));
                float q = (0.12 + 0.95 * min(sheen(place, going.x), 1.4) + 0.45 * going.x * s5 + 1.1 * calls + 1.1 * drawn) * (shimmer * 0.7 + 2.3 * glint) * born * ends * moment.w * (blurred ? 0.07 : 1.05) * clear(y);
                if (q > 0.02) {
                    u += 0.05 * hills(x, up).x;
                    float reach = blurred ? (3.0 + 5.0 * s1) * size.z * (1.0 - 0.5 * shape.w) : max((0.85 + 0.6 * s2 + 1.6 * pow(s1, 9.0)) * size.z * (1.0 - 0.45 * shape.w), 1.7);
                    v.shade = lit(tone(near(u), calls, drawn, run.z > 0.5 ? min(0.42 + 0.5 * glint + 0.06 * going.x, 1.0) : 0.15), q * (run.z > 0.5 ? 1.35 : 1.1));
                    v.spot = float3(at.a.zw, kind);
                    p = float2(u * size.x, y) + at.a.zw * reach;
                }
            }
            if (run.w > 0.5) { p.x = size.x - p.x; }
            v.position = p - float2($OriginX, 0.0);
            return v;
        }
    """

    /** Between its edges a thread is a fine line with a little breath around it. A particle is round, and flat where it is blurred. */
    internal const val Falls = """
        float falls(float3 spot) {
            if (spot.z < 0.5) { return 1.0; }
            float d = length(spot.xy);
            if (spot.z < 1.5) { float r = max(0.0, 1.0 - d); return 0.9 * exp(-d * d * 11.1) + 0.1 * r * r; }
            float inner = spot.z > 2.5 ? 0.9 : 0.6;
            return d < 0.45 ? mix(1.0, inner, d / 0.45) : max(0.0, inner * (1.0 - (d - 0.45) / 0.55));
        }
    """
    private const val Light = Falls + """
        float2 main(const Varyings v, out half4 color) {
            color = half4(v.shade * falls(v.spot));
            return v.position;
        }
    """
}
