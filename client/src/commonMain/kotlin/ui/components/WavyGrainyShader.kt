package dev.brahmkshatriya.echo.app.ui.components

import androidx.compose.ui.graphics.Color
import com.mikepenz.hypnoticcanvas.RuntimeEffect
import com.mikepenz.hypnoticcanvas.shaders.Shader
import dev.brahmkshatriya.echo.app.platform.DeviceMotion
import kotlin.time.TimeSource

// Constant indices keep the small control grid compatible with AGSL and SkSL.
private val FluidSamplingSource = buildString {
    append("vec2 fluidDisplacement(vec2 screenUv) {\n")
    // The viewport samples the interior of the larger field, with no damping at its edges.
    append("vec2 grid = clamp(screenUv * $FluidGridVisibleIntervals.0 + $FluidGridPadding.0, vec2(0.0), vec2(${FluidGridSize - 1}.0 - 0.0001));\n")
    append("vec2 blend = fract(grid); blend = blend * blend * (3.0 - 2.0 * blend);\n")
    for (row in 0 until FluidGridSize) {
        append("vec2 row$row = ")
        for (column in 0 until FluidGridSize - 1) {
            if (column < FluidGridSize - 2) append("grid.x < ${column + 1}.0 ? ")
            val index = row * FluidGridSize + column
            append("mix(uFlow[$index], uFlow[${index + 1}], blend.x)")
            if (column < FluidGridSize - 2) append(" : ")
        }
        append(";\n")
    }
    append("vec2 displacement = ")
    for (row in 0 until FluidGridSize - 1) {
        if (row < FluidGridSize - 2) append("grid.y < ${row + 1}.0 ? ")
        append("mix(row$row, row${row + 1}, blend.y)")
        if (row < FluidGridSize - 2) append(" : ")
    }
    append(";\nreturn displacement;\n}\n")
}

internal class WavyGrainyShader(
    private var colorA: Color,
    private var colorB: Color,
    private var colorC: Color,
    grainIntensity: Float = FilmGrainIntensity,
    private var artworkGrade: FluidColorGrade = FluidColorGrade(Color.White, Color.Black),
    private var vividPaletteFlow: Boolean = false,
    private var tones: FluidToneRange? = null,
) : Shader {
    private companion object {
        val motionStart = TimeSource.Monotonic.markNow()
    }

    override val name = "Fluid Flow"
    override val authorName = ""
    override val authorUrl = ""
    override val credit = "Fluid noise, adapted for Echo's palette and device motion"
    override val license = "MIT"
    override val licenseUrl = "https://opensource.org/license/mit"
    override val speedModifier = 0.25f

    private var runtimeEffect: RuntimeEffect? = null
    private var lastWidth = 0f
    private var lastHeight = 0f
    private val flow = FluidFlowState()
    private var beatTime = 0.0
    internal var grainIntensity = grainIntensity
        private set

    internal fun updateMotion(motion: DeviceMotion, deltaSeconds: Float, beatLevel: Float) {
        flow.update(motion, deltaSeconds, beatLevel)
        // Advance the phase faster on beats without rewinding it as the beat subsides.
        beatTime += deltaSeconds.coerceIn(0f, 0.1f) * flow.bassEnergy * 2.5f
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
        // One slow, continuous clock across all song backgrounds and motion changes.
        val motionTime = motionStart.elapsedNow().inWholeNanoseconds / 1_000_000_000.0
        runtimeEffect.setFloatUniform("uTime", ((motionTime + beatTime) * speedModifier).toFloat())
        runtimeEffect.setFloatUniform("uTilt", flow.tilt.x, flow.tilt.y)
        runtimeEffect.setFloatUniform("uCameraOffset", flow.cameraOffset.x, flow.cameraOffset.y)
        runtimeEffect.setFloatUniform("uFlow", flow.deformation)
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
        this.colorA = colorA
        this.colorB = colorB
        this.colorC = colorC
        this.grainIntensity = grainIntensity
        this.artworkGrade = artworkGrade
        this.vividPaletteFlow = vividPaletteFlow
        this.tones = tones
        val runtimeEffect = this.runtimeEffect ?: return
        applyMaterialUniforms(runtimeEffect)
    }

    override val sksl = """
uniform float uTime;
uniform vec3 uResolution;

uniform vec3 uColorA;
uniform vec3 uColorB;
uniform vec3 uColorC;
uniform vec2 uTilt;
uniform vec2 uCameraOffset;
uniform vec2 uFlow[${FluidGridSize * FluidGridSize}];
uniform shader uArtwork;
uniform vec2 uArtworkSize;
uniform float uArtworkMix;
uniform vec3 uArtworkMultiplier;
uniform vec3 uArtworkOffset;
uniform float uVividPaletteFlow;
uniform vec2 uToneRange;
uniform shader uNoise;
uniform vec2 uNoiseSize;

// Fluid noise. See files/licenses/fluid-shader.txt for the MIT notice.
float flowNoise(vec2 st) {
    // The precomputed path avoids 48 trigonometric hashes per output pixel.
    return uNoise.eval(st * (uNoiseSize / 8.0)).r;
}

float flowFbm(vec2 st) {
    float value = 0.0;
    float amplitude = 0.5;
    vec2 shift = st * 0.5;
    mat2 rotation = mat2(0.87758256, 0.47942554, -0.47942554, 0.87758256);
    for (int octave = 0; octave < 3; ++octave) {
        value += amplitude * flowNoise(st);
        st = rotation * st * 1.3 + shift;
        amplitude *= 0.5;
    }
    return value;
}

$FluidSamplingSource

vec3 shadeFluid(vec3 color, float field) {
    const vec3 luminanceWeights = vec3(0.2126, 0.7152, 0.0722);
    vec3 linearColor = mix(color / 12.92, pow((color + 0.055) / 1.055, vec3(2.4)),
        step(vec3(0.04045), color));
    float luminance = dot(linearColor, luminanceWeights);
    float tone = mix(uToneRange.x, uToneRange.y, field);
    float target = clamp(mix(luminance, tone, 0.78), uToneRange.x, uToneRange.y);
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
    float shortSide = max(min(uResolution.x, uResolution.y), 1.0);
    vec2 uv = fragCoord / shortSide;
    vec2 screenUv = fragCoord / uResolution.xy;
    vec2 displacement = fluidDisplacement(screenUv);
    // The camera barely moves; the fluid field follows measured pushes and settles over time.
    uv += uTilt * 0.02 + uCameraOffset * 0.01;
    uv -= displacement * 0.25;
    float t = uTime * (1.0 + 0.35 * uVividPaletteFlow);
    vec2 q = vec2(
        flowFbm(uv + vec2(t * 0.1, cos(t))),
        flowFbm(uv + vec2(t * 0.1, t))
    );
    vec2 r = vec2(
        flowFbm(0.5 * uv + 2.0 * q + vec2(t * 0.05, 0.0)),
        flowFbm(0.5 * uv + 2.0 * q + vec2(t * 0.1, 0.0))
    );
    r = (r - 0.5) * (1.6 + 0.45 * uVividPaletteFlow) + 0.5;
    // Backtrace the material itself so the layered noise cannot hide the input response.
    r -= displacement * 2.5;

    // Reflect at the material boundary so a strong splash does not clamp into a flat color.
    vec2 materialUv = 1.0 - abs(mod(r, 2.0) - 1.0);
    // The palette provides the base material while cover artwork comes in.
    vec2 paletteUv = smoothstep(vec2(0.0), vec2(1.0), materialUv);
    vec3 color = mix(
        mix(uColorA, uColorB, paletteUv.x),
        mix(uColorB, uColorC, paletteUv.x),
        paletteUv.y
    );
    if (uVividPaletteFlow > 0.5) {
        // Use the first noise field for defined lanes of app colors, advected with the material.
        vec2 bands = smoothstep(vec2(0.33, 0.38), vec2(0.52, 0.55), q - displacement * 1.5);
        color = mix(mix(uColorA, uColorB, bands.x), uColorC, bands.y);
    }
    vec4 artwork = uArtwork.eval(materialUv * uArtworkSize);
    // Grade the sampled material before mixing it into the graded palette.
    vec3 artworkColor = artwork.rgb * uArtworkMultiplier + uArtworkOffset * artwork.a;
    color = mix(color, artworkColor + color * (1.0 - artwork.a), uArtworkMix);

    if (uToneRange.y > uToneRange.x) {
        // Broad crossing fields ensure both tones are present even on flat artwork.
        // The same fluid motion warps their boundaries.
        vec2 fieldUv = screenUv - displacement * 0.45 + (q - vec2(0.42)) * 0.65;
        vec2 phase = 6.2831853 * vec2(
            dot(fieldUv, vec2(1.12, 0.46)) + 0.22 * materialUv.y,
            dot(fieldUv, vec2(-0.30, 0.94)) + 0.18 * materialUv.x
        ) + vec2(0.51, -0.37) * t;
        float field = smoothstep(-0.8, 0.8, dot(sin(phase), vec2(0.68, 0.32)));
        color = shadeFluid(color, field);
    }
    return vec4(color, 1.0);
}
"""
}
