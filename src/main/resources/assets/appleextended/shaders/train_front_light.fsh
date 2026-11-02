#version 120
#define MAX_LIGHTS 8

uniform sampler2D uDepth;
uniform mat4 uProj;
uniform vec3 uLightPos[MAX_LIGHTS];
uniform vec3 uLightDir[MAX_LIGHTS];
uniform vec4 uLightParam[MAX_LIGHTS];
uniform int uCount;
varying vec2 vUv;

const int STEPS = 24;
const float THICKNESS = 2.0;
const float NEAR_SKIP = 6.0;
const float NEAR_FADE_START = 2.0;
const float NEAR_FADE_END = 12.0;

float viewZ(float depth) {
    float ndcZ = depth * 2.0 - 1.0;
    return -uProj[3][2] / (ndcZ + uProj[2][2]);
}

vec3 viewPos(vec2 uv, float depth) {
    float z = viewZ(depth);
    vec2 ndc = uv * 2.0 - 1.0;
    return vec3(ndc.x * -z / uProj[0][0], ndc.y * -z / uProj[1][1], z);
}

float rand(vec2 p) {
    return fract(52.9829189 * fract(dot(p, vec2(0.06711056, 0.00583715))));
}

float shadow(vec3 P, vec3 L, float jitter) {
    float bias = 0.03 + 0.01 * (-P.z);
    float len = length(L - P);
    for (int i = 0; i < STEPS; ++i) {
        float t = (float(i) + jitter + 0.5) / float(STEPS);
        if ((1.0 - t) * len < NEAR_SKIP) return 1.0;
        vec3 S = mix(P, L, t);
        if (S.z > -0.05) return 1.0;
        vec4 clip = uProj * vec4(S, 1.0);
        vec2 uv = clip.xy / clip.w * 0.5 + 0.5;
        if (uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0) return 1.0;
        float d = texture2D(uDepth, uv).r;
        if (d >= 1.0) continue;
        float sceneZ = viewZ(d);
        float diff = sceneZ - S.z;
        if (diff > bias && diff < THICKNESS) return 0.0;
    }
    return 1.0;
}

void main() {
    float depth = texture2D(uDepth, vUv).r;
    vec3 P = viewPos(vUv, depth);
    vec3 N = normalize(cross(dFdx(P), dFdy(P)));
    if (dot(N, P) > 0.0) N = -N;
    if (depth >= 1.0) discard;

    float jitter = rand(gl_FragCoord.xy);
    float sum = 0.0;
    for (int i = 0; i < MAX_LIGHTS; ++i) {
        if (i >= uCount) break;
        vec4 prm = uLightParam[i];
        vec3 toL = uLightPos[i] - P;
        float dist = length(toL);
        if (dist > prm.x) continue;
        vec3 Ldir = toL / dist;
        float cd = dot(-Ldir, normalize(uLightDir[i]));
        float spot = smoothstep(prm.z, prm.y, cd);
        if (spot <= 0.0) continue;
        float ndl = max(dot(N, Ldir), 0.0);
        float att = 1.0 - smoothstep(0.0, prm.x, dist);
        float strength = spot * att * att * (0.25 + 0.75 * ndl);
        strength *= smoothstep(NEAR_FADE_START, NEAR_FADE_END, dist);
        if (strength <= 0.001) continue;
        strength *= shadow(P, uLightPos[i], jitter);
        sum += strength * prm.w;
    }
    gl_FragColor = vec4(vec3(1.0, 0.97, 0.88) * min(sum, 1.0), 1.0);
}
