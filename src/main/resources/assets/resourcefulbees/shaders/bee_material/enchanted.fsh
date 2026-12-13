#version 120

uniform sampler2D Material;
uniform sampler2D Lightmap;
uniform sampler2D Glint;
uniform vec2 Scroll;
uniform bool WorldLight;
uniform float Strength;
uniform float Hurt;
uniform int FogMode;

varying vec2 materialUv;
varying vec2 lightUv;
varying vec3 shade;
varying float fogDistance;

void main() {
    vec4 base = texture2D(Material, materialUv);
    base.rgb = mix(base.rgb * shade, vec3(1.0, 0.0, 0.0), Hurt);
    base.a = max(base.a, Strength);
    if (WorldLight) base *= texture2D(Lightmap, lightUv);

    const float c = 0.98480775;
    const float s = 0.17364818;
    vec2 glintUv = Scroll + mat2(c, s, -s, c) * (0.5 * materialUv);
    vec3 shine = Strength * texture2D(Glint, glintUv).rgb;
    base.rgb += shine * shine;

    float clear = 1.0;
    if (FogMode == 9729) { // GL_LINEAR
        clear = clamp((gl_Fog.end - fogDistance) / max(0.000001, gl_Fog.end - gl_Fog.start), 0.0, 1.0);
    } else if (FogMode == 2048) { // GL_EXP
        clear = exp(-gl_Fog.density * fogDistance);
    } else if (FogMode == 2049) { // GL_EXP2
        float depth = gl_Fog.density * fogDistance;
        clear = exp(-depth * depth);
    }
    gl_FragColor = vec4(mix(base.rgb, gl_Fog.color.rgb, (1.0 - clear) * gl_Fog.color.a), base.a);
}
