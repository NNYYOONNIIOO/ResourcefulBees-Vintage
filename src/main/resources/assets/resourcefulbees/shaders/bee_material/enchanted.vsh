#version 120

uniform vec2 UvScale;
uniform vec2 LightCoord;
uniform bool Directional;
uniform vec2 EnabledLights;
uniform bool RadialFog;

varying vec2 materialUv;
varying vec2 lightUv;
varying vec3 shade;
varying float fogDistance;

void main() {
    vec4 eye = gl_ModelViewMatrix * gl_Vertex;
    gl_Position = ftransform();
    materialUv = gl_MultiTexCoord0.xy * UvScale;
    lightUv = (gl_TextureMatrix[1] * vec4(LightCoord, 0.0, 1.0)).xy;
    fogDistance = RadialFog ? length(eye.xyz) : abs(eye.z);
    shade = vec3(1.0);
    if (Directional) {
        vec3 normal = normalize(gl_NormalMatrix * gl_Normal);
        vec3 l0 = gl_LightSource[0].diffuse.rgb * max(0.0, dot(normal, normalize(gl_LightSource[0].position.xyz)));
        vec3 l1 = gl_LightSource[1].diffuse.rgb * max(0.0, dot(normal, normalize(gl_LightSource[1].position.xyz)));
        shade = min(vec3(1.0), gl_LightModel.ambient.rgb + EnabledLights.x * l0 + EnabledLights.y * l1);
    }
}
