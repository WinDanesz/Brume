#version 120

// Positions are relative to the view entity's feet, which is where MC draws the world from.

uniform sampler2D depthTex;
uniform sampler2D gridTex;   // r = density / maxDensity, g = floor / heightScale, b = ceiling / heightScale
uniform sampler2D colorTex;  // rgb = colour, a = haze
uniform sampler2D styleTex;  // r = thinning / maxThinning, g = sun glow
uniform sampler3D noiseTex;

uniform mat4 invProj;
uniform mat4 invView;
uniform vec2 depthTexSize;
uniform float feetY;
uniform float heightScale;
uniform vec2 gridOffset;
uniform float gridSize;
uniform vec3 noiseOffset;    // feet position mod 192
uniform float time;
uniform float maxDensity;
uniform float minDensity;   // of gridTex.r
uniform float maxDist;
uniform vec2 slabY;
uniform vec3 fogColor;
uniform float fogMix;
uniform float patchiness;
uniform float maxSteps;
uniform float maxThinning;
uniform vec3 sunDir;         // the moon's at night
uniform vec3 sunColor;
uniform vec3 hazeColor;
uniform float hazeOnly;
uniform float hazeDist;      // how far away the sky counts as

const int STEP_LIMIT = 64;
const float MIN_STEPS = 6.0;
const float STEP_BLOCKS = 1.5;
const float HAZE_RANGE = 300.0;

float mistAt(vec3 p, out vec3 color, out float glow) {
    color = vec3(0.0);
    glow = 0.0;
    vec2 uv = (p.xz + gridOffset) / gridSize;
    if (uv.x <= 0.0 || uv.y <= 0.0 || uv.x >= 1.0 || uv.y >= 1.0) return 0.0;
    vec3 g = texture2D(gridTex, uv).rgb;
    if (g.r < minDensity) return 0.0;

    float y = p.y + feetY;
    float floorY = g.g * heightScale;
    float ceilY = g.b * heightScale;
    float h = y - floorY;

    vec2 style = texture2D(styleTex, uv).rg;
    float body = smoothstep(-1.5, 0.5, h) * exp(-max(h, 0.0) * style.r * maxThinning);
    float ceiling = 1.0 - smoothstep(ceilY - 6.0, ceilY + 3.0, y);
    if (body * ceiling < 0.001) return 0.0;

    vec3 w = p + noiseOffset;
    float banks = texture3D(noiseTex, vec3(w.x + time * 0.020, w.y * 2.0, w.z + time * 0.012) / 96.0).r;
    float detail = texture3D(noiseTex, vec3(w.x - time * 0.035, w.y * 1.5 + time * 0.01, w.z + time * 0.025) / 32.0).r;
    float shape = smoothstep(0.32, 0.78, banks * 0.75 + detail * 0.25);

    vec4 c = texture2D(colorTex, uv);
    color = c.rgb;
    glow = style.g;
    float haze = clamp(1.0 - patchiness * (1.0 - c.a), 0.0, 1.0);
    return g.r * maxDensity * body * ceiling * (haze + (1.0 - haze) * shape);
}

void main() {
    vec2 uv = gl_FragCoord.xy / depthTexSize;
    float depth = texture2D(depthTex, uv).r;

    vec4 viewPos = invProj * vec4(uv * 2.0 - 1.0, depth * 2.0 - 1.0, 1.0);
    viewPos /= viewPos.w;
    vec3 scenePos = (invView * vec4(viewPos.xyz, 1.0)).xyz;
    vec3 camPos = (invView * vec4(0.0, 0.0, 0.0, 1.0)).xyz;

    vec3 ray = scenePos - camPos;
    float sceneDist = length(ray);
    vec3 dir = ray / max(sceneDist, 0.0001);

    float toLight = max(dot(dir, sunDir), 0.0);
    float phase = 0.35 * pow(toLight, 4.0) + 1.2 * pow(toLight, 32.0);

    if (hazeOnly > 0.5) {
        float hazeAmount = 1.0 - exp(-(depth >= 1.0 ? hazeDist : min(sceneDist, hazeDist)) / HAZE_RANGE);
        vec3 light = hazeColor * phase * hazeAmount;
        if (max(light.r, max(light.g, light.b)) < 0.002) discard;
        gl_FragColor = vec4(light, 1.0);
        return;
    }
    if (depth >= 1.0) sceneDist = maxDist;
    float tMax = min(sceneDist, maxDist);

    float camY = camPos.y + feetY;
    float tEnter = 0.0;
    float tExit = tMax;
    if (abs(dir.y) > 0.0001) {
        float ta = (slabY.x - camY) / dir.y;
        float tb = (slabY.y - camY) / dir.y;
        tEnter = max(tEnter, min(ta, tb));
        tExit = min(tExit, max(ta, tb));
    } else if (camY < slabY.x || camY > slabY.y) {
        discard;
    }
    if (tExit <= tEnter) discard;

    float segment = tExit - tEnter;
    float steps = clamp(ceil(segment / STEP_BLOCKS), MIN_STEPS, maxSteps);
    float stepLen = segment / steps;
    // interleaved gradient noise, trades banding for grain
    float jitter = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
    float t = tEnter + stepLen * jitter;

    vec3 glowLight = sunColor * phase;

    float transmittance = 1.0;
    vec3 gathered = vec3(0.0);
    for (int i = 0; i < STEP_LIMIT; i++) {
        if (float(i) >= steps) break;
        vec3 color;
        float glow;
        float d = mistAt(camPos + dir * t, color, glow);
        if (d > 0.0) {
            float absorbed = 1.0 - exp(-d * stepLen);
            gathered += (color + glowLight * glow) * transmittance * absorbed;
            transmittance *= 1.0 - absorbed;
            if (transmittance < 0.02) break;
        }
        t += stepLen;
    }

    if (transmittance > 0.995) discard;
    vec3 mist = gathered * (1.0 - fogMix) + fogColor * fogMix * (1.0 - transmittance);
    gl_FragColor = vec4(mist, transmittance);
}
