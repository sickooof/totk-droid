#version 450
layout(set = 0, binding = 0) uniform sampler2D picture;
layout(location = 0) in vec2 uv;
layout(location = 0) out vec4 colour;

// Compiled away per-pipeline via Vulkan specialization constants (zero runtime branch cost).
// COLOR_PRESET:  0=off, 1=graded (Moody + Fog), 2=hdr_vibrance.
// SHADER_PRESET: 0=off, 1=clarity_vivid, 2=clarity.
layout(constant_id = 0) const int COLOR_PRESET = 0;
layout(constant_id = 1) const int SHADER_PRESET = 0;
// IS_LINEAR: 1 when sampling an sRGB view into an sRGB attachment (linear values),
//            0 when sampling/writing UNORM (sRGB-encoded values directly).
layout(constant_id = 2) const int IS_LINEAR = 0;

vec3 to_srgb(vec3 c) {
    c = clamp(c, 0.0, 1.0);
    return mix(c * 12.92, 1.055 * pow(c, vec3(1.0 / 2.4)) - 0.055, step(vec3(0.0031308), c));
}

vec3 to_lin(vec3 c) {
    c = clamp(c, 0.0, 1.0);
    return mix(c / 12.92, pow((c + 0.055) / 1.055, vec3(2.4)), step(vec3(0.04045), c));
}

float luma(vec3 c) {
    return dot(c, vec3(0.2126, 0.7152, 0.0722));
}

vec3 apply_vibrance(vec3 c, float amount) {
    float mx = max(c.r, max(c.g, c.b));
    float mn = min(c.r, min(c.g, c.b));
    float sat = mx - mn;
    float y = luma(c);
    return mix(vec3(y), c, 1.0 + amount * (1.0 - sat));
}

vec3 s_curve(vec3 c, float strength) {
    vec3 s = c * c * (3.0 - 2.0 * c);
    return mix(c, s, strength);
}

vec3 apply_color(vec3 c) {
    if (COLOR_PRESET == 1) {
        // Graded (Moody + Fog): deeper cinematic shadows, cool-teal shadow / warm highlight split,
        // soft fog-like highlight lift and restrained vividness.
        c = clamp((c - 0.015) / 0.985, 0.0, 1.0);
        c = pow(c, vec3(1.08));
        c = s_curve(c, 0.34);
        float y = luma(c);
        vec3 shadow_tint = vec3(-0.022, 0.004, 0.026);
        vec3 high_tint = vec3(0.030, 0.013, -0.020);
        float w_sh = (1.0 - y) * (1.0 - y);
        float w_hi = y * y;
        c += shadow_tint * w_sh + high_tint * w_hi;
        c = mix(c, vec3(y) + vec3(0.01, 0.015, 0.018), smoothstep(0.58, 0.96, y) * 0.08);
        c = mix(vec3(luma(c)), c, 0.94);
        c = apply_vibrance(c, 0.14);
        return clamp(c, 0.0, 1.0);
    }
    if (COLOR_PRESET == 2) {
        // HDR Vibrance: rich perceptual color pop, crisp mid-contrast, smooth highlight roll-off.
        c = pow(clamp(c, 0.0, 1.0), vec3(1.04));
        c = s_curve(c, 0.22);
        c = apply_vibrance(c, 0.36);
        float y = luma(c);
        c = mix(vec3(y), c, 1.06);
        c += vec3(0.016, 0.006, -0.010) * (y * y);
        c = c * (1.0 + 0.10 * c) / (1.0 + 0.07 * c);
        return clamp(c, 0.0, 1.0);
    }
    return c;
}

vec3 apply_shader(vec3 c) {
    if (SHADER_PRESET == 1) {
        // Shader Preset Clarity 2.0 - Vivid: de-hazed blacks, punchy contrast, lush saturation.
        c = clamp((c - 0.020) / 0.980, 0.0, 1.0);
        c = s_curve(c, 0.30);
        c = clamp((c - 0.5) * 1.08 + 0.5, 0.0, 1.0);
        c = apply_vibrance(c, 0.30);
        float y = luma(c);
        c = mix(vec3(y), c, 1.12);
        return clamp(c, 0.0, 1.0);
    }
    if (SHADER_PRESET == 2) {
        // Shader Preset Clarity 2.0 - Clarity: crisp de-haze, balanced contrast, clean natural tone.
        c = clamp((c - 0.024) / 0.976, 0.0, 1.0);
        c = s_curve(c, 0.26);
        float y = luma(c);
        c += vec3(0.010, 0.004, -0.008) * (y * y);
        c = apply_vibrance(c, 0.14);
        return clamp(c, 0.0, 1.0);
    }
    return c;
}

void main() {
    vec3 rgb = textureLod(picture, uv, 0.0).rgb;
    if (COLOR_PRESET != 0 || SHADER_PRESET != 0) {
        if (IS_LINEAR != 0) {
            rgb = to_lin(apply_shader(apply_color(to_srgb(rgb))));
        } else {
            rgb = apply_shader(apply_color(rgb));
        }
    }
    colour = vec4(rgb, 1.0);
}
