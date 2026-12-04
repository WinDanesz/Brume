#version 120

// Positions are relative to the view entity's feet, which is where MC draws the world from.

uniform sampler2D depthTex;
uniform sampler2D gridTex;   // r = density / maxDensity, g = floor / heightScale, b = ceiling / heightScale, a = open sea
uniform sampler2D colorTex;  // rgb = colour, a = haze
uniform sampler2D styleTex;  // r = thinning / maxThinning, g = sun glow, b = wind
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
uniform float windOffset;   // blocks the wind has carried the mist, mod 192
uniform float gust;
uniform float flash;        // lightning, 0 to 1
uniform float seaY;         // the surface of still water at sea level
uniform float seaStorm;     // 0 calm to 1 thunderstorm
uniform float seaStrength;  // 0 draws no waves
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
// Whole steps, so the noise still lines up when noiseOffset wraps at 192; blows toward -X (west)
const vec2 WIND_DIR = vec2(-1.0, 0.0);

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

    vec3 style = texture2D(styleTex, uv).rgb;
    float body = smoothstep(-1.5, 0.5, h) * exp(-max(h, 0.0) * style.r * maxThinning);
    float ceiling = 1.0 - smoothstep(ceilY - 6.0, ceilY + 3.0, y);
    if (body * ceiling < 0.001) return 0.0;

    vec3 w = p + noiseOffset;
    float banks = texture3D(noiseTex, vec3(w.x + time * 0.020, w.y * 2.0, w.z + time * 0.012) / 96.0).r;
    float detail = texture3D(noiseTex, vec3(w.x - time * 0.035, w.y * 1.5 + time * 0.01, w.z + time * 0.025) / 32.0).r;
    float shape = smoothstep(0.32, 0.78, banks * 0.75 + detail * 0.25);

    float gusting = 1.0;
    if (style.b > 0.004) {
        // stretched along the wind into sheets and streaks; the streaks blow twice as fast
        vec2 a = vec2(dot(w.xz, WIND_DIR), dot(w.xz, vec2(-WIND_DIR.y, WIND_DIR.x)));
        // small enough to see racing past inside a storm you can only see 15 blocks into
        float sheets = texture3D(noiseTex, vec3((a.x - windOffset) / 64.0, (w.y + time * 0.02) / 24.0, a.y / 24.0)).r;
        float streaks = texture3D(noiseTex, vec3((a.x - windOffset * 2.0) / 24.0, (w.y * 1.5 - time * 0.03) / 8.0, a.y / 8.0)).r;
        float windy = smoothstep(0.38, 0.72, sheets * 0.55 + streaks * 0.45);
        shape = mix(shape, windy, style.b);
        gusting = mix(1.0, gust, style.b);
    }

    vec4 c = texture2D(colorTex, uv);
    color = c.rgb;
    glow = style.g;
    // wind sweeps out the gaps between the streaks, or the even part of the mist hides them
    float haze = clamp(1.0 - patchiness * (1.0 - c.a), 0.0, 1.0) * (1.0 - 0.75 * style.b);
    return g.r * maxDensity * body * ceiling * gusting * (haze + (1.0 - haze) * shape);
}

// Whole waves per 192 blocks, so they line up when noiseOffset wraps
float wave(vec2 w, vec2 n, float amp, inout vec2 grad) {
    vec2 k = n * (6.2831853 / 192.0);
    // deep water: longer waves run faster
    float omega = sqrt(length(k)) * 0.12;
    float phase = dot(k, w) - mod(time * omega, 6.2831853);
    grad += amp * k * cos(phase);
    return amp * sin(phase);
}

// The water stays flat; its light changes as if swells ran over it. Scene colour becomes scene * mul + add.
bool shadeSea(vec3 camPos, vec3 dir, float sceneDist, float depth, inout vec3 add, inout float mul) {
    float camY = camPos.y + feetY;
    if (camY < seaY || dir.y > -0.0001) return false;
    float dist = (seaY - camY) / dir.y;
    // the view reaches the surface unless something stands in front of it
    if (depth < 1.0 && dist > sceneDist + 0.05 + dist * 0.002) return false;
    vec3 p = camPos + dir * dist;
    vec2 uv = (p.xz + gridOffset) / gridSize;
    if (uv.x <= 0.0 || uv.y <= 0.0 || uv.x >= 1.0 || uv.y >= 1.0) return false;
    float mask = texture2D(gridTex, uv).a;
    if (mask < 0.01) return false;
    // the open-sea swells ease off toward the shore, where the surf takes over
    float sea = mask * seaStrength;
    // vanilla leaves water out of the depth buffer, so what's behind the surface is the sea floor
    float waterDepth = depth < 1.0 ? (sceneDist - dist) * -dir.y : 64.0;

    vec2 w = p.xz + noiseOffset.xz;
    // they roll the way the wind blows
    vec2 grad = vec2(0.0);
    float h = (wave(w, vec2(-8.0, 1.0), 0.50, grad)
            + wave(w, vec2(-5.0, -3.0), 0.35, grad)
            + wave(w, vec2(-13.0, 4.0), 0.22, grad)
            + wave(w, vec2(-3.0, 11.0), 0.14, grad)
            + wave(w, vec2(-21.0, -7.0), 0.10, grad)
            + wave(w, vec2(-31.0, 9.0), 0.06, grad)
            + wave(w, vec2(-11.0, -26.0), 0.05, grad)) / 1.42;
    // far off the swells shimmer into noise, so only the glints stay
    float fade = 1.0 - smoothstep(70.0, 280.0, dist);
    grad *= (1.3 + 1.4 * seaStorm) * mix(0.35, 1.0, fade);

    // ripples: the slope of drifting noise, so the swells aren't just regular bands
    vec3 r = vec3(w.x - windOffset * 0.25, time * 0.004, w.y) / vec3(16.0, 1.0, 16.0);
    float r0 = texture3D(noiseTex, r).r;
    vec2 ripple = vec2(texture3D(noiseTex, r + vec3(0.02, 0.0, 0.0)).r - r0, texture3D(noiseTex, r + vec3(0.0, 0.0, 0.02)).r - r0) * 4.0;
    grad += ripple * (0.6 + 0.8 * seaStorm) * fade;
    vec3 n = normalize(vec3(-grad.x, 1.0, -grad.y));

    // water shows the sky in proportion to Fresnel, which swings hard as each wave tilts toward or away from you
    float facing = max(dot(-dir, n), 0.0);
    float fresnel = 0.03 + 0.97 * pow(1.0 - facing, 5.0);
    float flatFresnel = 0.03 + 0.97 * pow(1.0 - max(-dir.y, 0.0), 5.0);
    float sky = clamp(0.25 + (fresnel - flatFresnel) * 2.5 + (dot(n, sunDir) - sunDir.y) * 0.8, 0.0, 1.0);
    float trough = 1.0 - (0.5 - 0.5 * h) * (0.25 + 0.2 * seaStorm) * fade;
    float glint = pow(max(dot(reflect(dir, n), sunDir), 0.0), mix(300.0, 90.0, seaStorm));

    vec2 a = vec2(dot(w, WIND_DIR), dot(w, vec2(-WIND_DIR.y, WIND_DIR.x)));
    float streaks = texture3D(noiseTex, vec3((a.x - windOffset * 0.5) / 24.0, time * 0.002, a.y / 8.0)).r;
    float foam = smoothstep(0.5, 0.75, streaks) * smoothstep(-0.1, 0.6, h) * seaStorm * fade;

    // fogColor stands in for daylight
    float brightness = dot(fogColor, vec3(0.3, 0.5, 0.2));
    float day = clamp(brightness * 1.5, 0.0, 1.0);
    // foam is white, lit as brightly as the sky is, not tinted the sky's blue
    vec3 foamColor = vec3(1.0, 0.98, 0.94) * brightness;
    float shallow = 1.0 - smoothstep(0.5, 6.0, waterDepth);
    // low sun shining through the thin tops of the swells
    float backlit = pow(max(dot(dir, sunDir), 0.0), 3.0) * max(h, 0.0) * fade;

    // lines of surf rolling in to the shore: a band moves toward shallower water as time goes on
    float surf = smoothstep(0.35, 0.85, 0.5 + 0.5 * sin(waterDepth * 1.4 + time * 0.07 + r0 * 3.0))
            * (1.0 - smoothstep(1.0, 4.5, waterDepth));
    // and a lapping edge where the water thins out over the sand
    float lap = 1.0 - smoothstep(0.2, 1.3 + 0.5 * sin(time * 0.05 + (w.x + w.y) * (6.2831853 * 5.0 / 192.0)), waterDepth);
    // the power gives the patches a dense core that thins out at the fringes
    float shoreFoam = pow(clamp((surf * (0.5 + 0.4 * seaStorm) + lap * 0.8) * smoothstep(0.15, 0.7, r0 + 0.2), 0.0, 1.0), 0.7) * seaStrength;
    // spray hanging about a block over the surf: the flatter the view, the more of it the ray passes through
    float sprayPath = min(1.2 / max(-dir.y, 0.02), 40.0);
    float shoreZone = 1.0 - smoothstep(0.3, 4.0, waterDepth);
    float spray = (1.0 - exp(-sprayPath * 0.05 * shoreZone * (0.6 + 0.6 * seaStorm) * (0.7 + 0.6 * r0))) * seaStrength;

    // blending clamps alpha to 1, so everything that brightens goes through add
    mul = mix(1.0, trough * (1.0 - sky * 0.65) * (1.0 - foam * 0.8), sea) * (1.0 - shoreFoam * 0.75);
    add = (fogColor * sky * 0.75 + foamColor * foam * 0.9 + sunColor * glint * 6.0
            + vec3(0.10, 0.35, 0.30) * backlit * day * 0.6) * sea
            + vec3(0.05, 0.22, 0.20) * shallow * (1.0 - shoreFoam) * day * 0.8 * seaStrength
            + foamColor * 0.75 * shoreFoam;
    mul *= 1.0 - spray;
    add = add * (1.0 - spray) + foamColor * 0.85 * spray;
    return true;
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
    vec3 seaAdd = vec3(0.0);
    float seaMul = 1.0;
    bool sea = seaStrength > 0.0 && shadeSea(camPos, dir, sceneDist, depth, seaAdd, seaMul);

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
        tExit = tEnter;
    }
    float transmittance = 1.0;
    vec3 gathered = vec3(0.0);
    if (tExit > tEnter) {
        float segment = tExit - tEnter;
        float steps = clamp(ceil(segment / STEP_BLOCKS), MIN_STEPS, maxSteps);
        float stepLen = segment / steps;
        // interleaved gradient noise, trades banding for grain
        float jitter = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
        float t = tEnter + stepLen * jitter;

        vec3 glowLight = sunColor * phase;

        for (int i = 0; i < STEP_LIMIT; i++) {
            if (float(i) >= steps) break;
            vec3 color;
            float glow;
            float d = mistAt(camPos + dir * t, color, glow);
            if (d > 0.0) {
                float absorbed = 1.0 - exp(-d * stepLen);
                gathered += (color + glowLight * glow + vec3(0.75, 0.8, 0.9) * flash) * transmittance * absorbed;
                transmittance *= 1.0 - absorbed;
                if (transmittance < 0.02) break;
            }
            t += stepLen;
        }
    }

    if (transmittance > 0.995 && !sea) discard;
    vec3 mist = gathered * (1.0 - fogMix) + fogColor * fogMix * (1.0 - transmittance);
    gl_FragColor = vec4(seaAdd * transmittance + mist, seaMul * transmittance);
}
