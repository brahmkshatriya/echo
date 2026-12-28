package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.mikepenz.hypnoticcanvas.RuntimeEffect
import com.mikepenz.hypnoticcanvas.shaders.Shader
import dev.brahmkshatriya.echo.app.platform.DeviceMotion
import kotlin.time.TimeSource

// Constant indices keep the small control grid compatible with AGSL and SkSL.
private val FluidSamplingSource = buildString {
    append("vec2 fluidDisplacement(vec2 screenUv) {\n")
    // The viewport samples the interior of the larger field, with no damping at its edges.
    append("vec2 grid = clamp(screenUv * $FLUID_GRID_VISIBLE_INTERVALS.0 + $FLUID_GRID_PADDING.0, vec2(0.0), vec2(${FLUID_GRID_SIZE - 1}.0 - 0.0001));\n")
    append("vec2 blend = fract(grid); blend = blend * blend * (3.0 - 2.0 * blend);\n")
    for (row in 0 until FLUID_GRID_SIZE) {
        append("vec2 row$row = ")
        for (column in 0 until FLUID_GRID_SIZE - 1) {
            if (column < FLUID_GRID_SIZE - 2) append("grid.x < ${column + 1}.0 ? ")
            val index = row * FLUID_GRID_SIZE + column
            append("mix(uFlow[$index], uFlow[${index + 1}], blend.x)")
            if (column < FLUID_GRID_SIZE - 2) append(" : ")
        }
        append(";\n")
    }
    append("vec2 displacement = ")
    for (row in 0 until FLUID_GRID_SIZE - 1) {
        if (row < FLUID_GRID_SIZE - 2) append("grid.y < ${row + 1}.0 ? ")
        append("mix(row$row, row${row + 1}, blend.y)")
        if (row < FLUID_GRID_SIZE - 2) append(" : ")
    }
    append(";\nreturn displacement;\n}\n")
}

internal class WavyGrainyShader(
    private var colorA: Color,
    private var colorB: Color,
    private var colorC: Color,
    grainIntensity: Float = FILM_GRAIN_INTENSITY,
    private var artworkGrade: FluidColorGrade = FluidColorGrade(Color.White, Color.Black),
    private var vividPaletteFlow: Boolean = false,
    private var tones: FluidToneRange? = null,
) : Shader {
    private companion object {
        val motionStart = TimeSource.Monotonic.markNow()
    }

    override val name = "Liquid Glass Caustics"
    override val authorName = ""
    override val authorUrl = ""
    override val credit = "Procedural liquid glass caustics for Echo's palette, beat, and motion"
    override val license = "MIT"
    override val licenseUrl = "https://opensource.org/license/mit"
    override val speedModifier = 0.25f

    private var runtimeEffect: RuntimeEffect? = null
    private var lastWidth = 0f
    private var lastHeight = 0f
    private val flow = FluidFlowState(
        initialElapsedSeconds = (motionStart.elapsedNow().inWholeNanoseconds / 1_000_000_000.0).toFloat(),
    )
    internal var grainIntensity = grainIntensity
        private set
    internal var materialVersion by mutableIntStateOf(0)
        private set

    internal fun updateMotion(motion: DeviceMotion, deltaSeconds: Float, beatLevel: Float) {
        flow.update(motion, deltaSeconds, beatLevel)
    }

    override fun applyUniforms(
        runtimeEffect: RuntimeEffect,
        time: Float,
        width: Float,
        height: Float,
    ) {
        val newEffect = this.runtimeEffect !== runtimeEffect
        if (newEffect) {
            this.runtimeEffect = runtimeEffect
            applyMaterialUniforms(runtimeEffect)
        }
        if (newEffect || width != lastWidth || height != lastHeight) {
            runtimeEffect.setFloatUniform("uResolution", width, height, 0f)
            lastWidth = width
            lastHeight = height
        }
        runtimeEffect.setFloatUniform("uTilt", flow.tilt.x, flow.tilt.y)
        runtimeEffect.setFloatUniform("uCameraOffset", flow.cameraOffset.x, flow.cameraOffset.y)
        runtimeEffect.setFloatUniform("uCameraAngle", flow.cameraAngle)
        runtimeEffect.setFloatUniform("uFlow", flow.deformation)
        runtimeEffect.setFloatUniform("uPhaseA", flow.phaseAX, flow.phaseAY)
        runtimeEffect.setFloatUniform("uPhaseB", flow.phaseBX, flow.phaseBY)
        runtimeEffect.setFloatUniform("uPhaseC", flow.phaseCX, flow.phaseCY, flow.morphAngle)
        runtimeEffect.setFloatUniform("uFoldGain", flow.foldGain)
        runtimeEffect.setFloatUniform("uEnergy", flow.bassEnergy)
        runtimeEffect.setFloatUniform("uVortex0", flow.vortex0X, flow.vortex0Y, flow.vortex0Spin)
        runtimeEffect.setFloatUniform("uVortex1", flow.vortex1X, flow.vortex1Y, flow.vortex1Spin)
    }

    private fun applyColor(
        runtimeEffect: RuntimeEffect, name: String, color: Color,
    ) = runtimeEffect.setFloatUniform(name, color.red, color.green, color.blue)

    private fun applyMaterialUniforms(runtimeEffect: RuntimeEffect) {
        applyColor(runtimeEffect, "uColorA", colorA)
        applyColor(runtimeEffect, "uColorB", colorB)
        applyColor(runtimeEffect, "uColorC", colorC)
        applyColor(runtimeEffect, "uArtworkMultiplier", artworkGrade.multiplier)
        applyColor(runtimeEffect, "uArtworkOffset", artworkGrade.offset)
        runtimeEffect.setFloatUniform("uVividPaletteFlow", if (vividPaletteFlow) 1f else 0f)
        val range = tones
        runtimeEffect.setFloatUniform("uToneRange", range?.shadow ?: 0f, range?.highlight ?: 0f)
    }

    fun changeColor(
        colorA: Color = this.colorA,
        colorB: Color = this.colorB,
        colorC: Color = this.colorC,
        grainIntensity: Float = this.grainIntensity,
        artworkGrade: FluidColorGrade = this.artworkGrade,
        vividPaletteFlow: Boolean = this.vividPaletteFlow,
        tones: FluidToneRange? = this.tones,
    ) {
        val changed =
            this.colorA != colorA ||
                this.colorB != colorB ||
                this.colorC != colorC ||
                this.grainIntensity != grainIntensity ||
                this.artworkGrade != artworkGrade ||
                this.vividPaletteFlow != vividPaletteFlow ||
                this.tones != tones
        if (!changed) return
        this.colorA = colorA
        this.colorB = colorB
        this.colorC = colorC
        this.grainIntensity = grainIntensity
        this.artworkGrade = artworkGrade
        this.vividPaletteFlow = vividPaletteFlow
        this.tones = tones
        materialVersion++
        val runtimeEffect = this.runtimeEffect ?: return
        applyMaterialUniforms(runtimeEffect)
    }

    override val sksl = """
uniform vec3 uResolution;

uniform vec3 uColorA;
uniform vec3 uColorB;
uniform vec3 uColorC;
uniform vec2 uTilt;
uniform vec2 uCameraOffset;
uniform float uCameraAngle;
uniform vec2 uFlow[${FLUID_GRID_SIZE * FLUID_GRID_SIZE}];
uniform vec2 uPhaseA;
uniform vec2 uPhaseB;
uniform vec3 uPhaseC;
uniform float uFoldGain;
uniform float uEnergy;
uniform vec3 uVortex0;
uniform vec3 uVortex1;
uniform shader uArtwork;
uniform vec2 uArtworkSize;
uniform float uArtworkMix;
uniform vec3 uArtworkMultiplier;
uniform vec3 uArtworkOffset;
uniform float uVividPaletteFlow;
uniform vec2 uToneRange;

mat2 rot2(float a) {
    float c = cos(a);
    float s = sin(a);
    return mat2(c, -s, s, c);
}

$FluidSamplingSource

vec2 applyCurlVortices(vec2 q, vec2 aspectScale) {
    vec2 c0 = (uVortex0.xy - 0.5) * aspectScale;
    vec2 d0 = q - c0;
    float w0 = exp(-dot(d0, d0) * 0.85);
    q = c0 + rot2(uVortex0.z * w0) * d0;

    vec2 c1 = (uVortex1.xy - 0.5) * aspectScale;
    vec2 d1 = q - c1;
    float w1 = exp(-dot(d1, d1) * 0.85);
    q = c1 + rot2(uVortex1.z * w1) * d1;
    return q;
}

vec3 shadeFluid(vec3 color, float field, float chromaBoost) {
    const vec3 luminanceWeights = vec3(0.2126, 0.7152, 0.0722);
    vec3 linearColor = mix(color / 12.92, pow((color + 0.055) / 1.055, vec3(2.4)),
        step(vec3(0.04045), color));
    float baseLuminance = dot(linearColor, luminanceWeights);
    // Keep chroma boosts strictly inside the gamut so no channel hard-clips to zero.
    float minChannel = min(linearColor.r, min(linearColor.g, linearColor.b));
    float maxSafeBoost = baseLuminance > 0.0001 && minChannel < baseLuminance
        ? (baseLuminance * 0.92) / (baseLuminance - minChannel)
        : chromaBoost;
    float safeBoost = min(chromaBoost, max(1.0, maxSafeBoost));
    linearColor = vec3(baseLuminance) + (linearColor - vec3(baseLuminance)) * safeBoost;
    float luminance = dot(linearColor, luminanceWeights);
    float tone = mix(uToneRange.x, uToneRange.y, field);
    float target = clamp(mix(luminance, tone, 0.84), uToneRange.x, uToneRange.y);
    // Adjust exposure first to keep the material's hue. Use white for highlight headroom
    // only once the strongest channel reaches the display gamut.
    float peak = max(linearColor.r, max(linearColor.g, linearColor.b));
    float gain = min(target / max(luminance, 0.00001), 1.0 / max(peak, 0.00001));
    vec3 exposed = linearColor * gain;
    float exposedLuminance = luminance * gain;
    float lift = clamp((target - exposedLuminance) / max(1.0 - exposedLuminance, 0.00001), 0.0, 1.0);
    vec3 shaded = mix(exposed, vec3(1.0), lift);
    return mix(shaded * 12.92, 1.055 * pow(shaded, vec3(0.4166667)) - 0.055,
        step(vec3(0.0031308), shaded));
}

vec4 main(vec2 fragCoord) {
    float refSize = max(max(uResolution.x, uResolution.y), 1.0);
    vec2 screenUv = fragCoord / max(uResolution.xy, vec2(1.0));
    vec2 p = (fragCoord - 0.5 * uResolution.xy) / refSize;
    vec2 displacement = fluidDisplacement(screenUv);
    p += uTilt * 0.02 + uCameraOffset * 0.01;
    p = rot2(uCameraAngle) * p;

    float scale = 2.45;
    float fold = 1.0 + uFoldGain * 0.22;
    vec2 q = p * scale;
    // Inject gentle directional displacement inside the fold so motion bends curves organically.
    q -= displacement * 0.45;
    q.x += 0.36 * fold * sin(q.y * 1.55 + uPhaseA.x) + 0.20 * cos(q.x * 1.25 - uPhaseA.y);
    q.y += 0.36 * fold * cos(q.x * 1.45 - uPhaseB.x) + 0.20 * sin(q.y * 1.35 + uPhaseB.y);
    q = applyCurlVortices(q, (uResolution.xy / refSize) * scale);

    vec2 materialUv = vec2(
        smoothstep(-1.05, 1.05, q.x * 0.68 + 0.24 * sin(uPhaseC.x)),
        smoothstep(-1.05, 1.05, q.y * 0.68 + 0.24 * cos(uPhaseC.y))
    );
    vec3 primaryFlow = mix(uColorA, uColorB, materialUv.x * 0.65);
    vec3 color = mix(primaryFlow, uColorC, materialUv.y * 0.24);
    if (uVividPaletteFlow > 0.5) {
        vec2 bands = smoothstep(vec2(0.20, 0.28), vec2(0.78, 0.84), materialUv);
        color = mix(mix(uColorA, uColorB, bands.x * 0.72), uColorC, bands.y * 0.35);
    }

    vec4 artwork = uArtwork.eval(materialUv * uArtworkSize);
    vec3 artworkColor = artwork.rgb * uArtworkMultiplier + uArtworkOffset * artwork.a;
    // Only near-black 8-bit artwork pixels (all channels tiny) carry quantization noise whose hue
    // explodes when exposed upward; fall back to the dominant primary/secondary colors there so
    // deep greens, blues, and reds in the cover are preserved faithfully without hue drift.
    float artPeak = max(artwork.r, max(artwork.g, artwork.b));
    float reliableArt = smoothstep(0.025, 0.095, artPeak);
    vec3 darkFallback = mix(uColorA, uColorB, materialUv.x * 0.5);
    vec3 sampledArt = mix(darkFallback, artworkColor, reliableArt);
    color = mix(color, sampledArt + color * (1.0 - artwork.a), uArtworkMix);

    // Liquid glass caustic crests driven by continuously rotating & evolving wave interference.
    vec2 rq = rot2(uPhaseC.z) * q;
    float w1 = sin(rq.x * 2.25 + rq.y * 1.45 + uPhaseA.x);
    float w2 = sin(rq.x * -1.65 + rq.y * 2.45 - uPhaseB.x + 1.4);
    float w3 = sin(q.x * 1.35 - q.y * 1.85 + uPhaseC.x);
    // Round and widen the caustic V-crease into a soft defocused bloom when beats hit,
    // returning to a sharp, crisp crease when idle or paused (uEnergy == 0).
    float creaseSum = w1 + w2 + w3 * 0.55;
    float creaseBlur = 0.58 * uEnergy;
    float softenedCrease = creaseBlur > 0.0001
        ? sqrt(creaseSum * creaseSum + creaseBlur * creaseBlur) - creaseBlur
        : abs(creaseSum);
    float creaseFalloff = mix(0.85, 0.46, uEnergy);
    float causticBase = max(0.0001, 1.0 - softenedCrease * creaseFalloff);
    float caustic = pow(causticBase, mix(5.2, 1.9, uEnergy)) * mix(1.0, 0.86, uEnergy);
    float depth = smoothstep(-1.4, 1.4, w1 - w2);

    if (uToneRange.y > uToneRange.x) {
        // Drive Echo's WCAG-safe tone range directly with the caustic ridges so light & dark
        // themes both show crisp glowing liquid-glass highlights without washing out text.
        float isLight = step(0.3, uToneRange.x);
        float causticWeight = mix(0.86, 0.92, isLight) + 0.08 * uEnergy;
        float depthWeight = mix(0.24, 0.20, isLight);
        float field = clamp(depth * depthWeight + caustic * causticWeight, 0.0, 1.0);
        float chromaBoost = mix(1.32, 1.28, isLight) + 0.14 * caustic;
        color = shadeFluid(color, field, chromaBoost);
    } else {
        float glow = caustic * (0.34 + 0.14 * uEnergy);
        color = clamp(color + mix(uColorA, uColorB, 0.45) * glow, 0.0, 1.0);
    }
    return vec4(color, 1.0);
}
"""
}
