#version 330

#define TWO_PI 6.28318530718f

uniform sampler2D DiffuseSampler;
uniform sampler2D ImageSampler;
in vec2 texCoord;
out vec4 fragColor;

layout(std140) uniform OutlineConfig {
    vec4 color;
    vec4 color2;
    vec2 resolution;
    vec2 texelSize;
    float factor;
    float radius;
    float time;
    float mixFactor;
    float saturation;
    float brightness;
    float glowRadius;
    int sobel;
    int syncColor;
    int mode;
    int image;
    int samples;
    int steps;
    int dots;
    int dotRadius;
    int mixColor;
    int fastOutline;
    int glow;
    int inner;
};

vec4 outline(vec2 coords)
{
    vec4 color = vec4(0.0f);
    float minDist = 1.6f;
    float stepSize = 0.4f;
    for (float r = stepSize; r < 0.8f; r += stepSize)
    {
        for (int i = 0; i < 10; ++i)
        {
            float angle = float(i) * TWO_PI / float(10);
            vec2 offset = vec2(cos(angle), sin(angle)) * r;
            vec2 offsetCoord = coords + offset * texelSize;

            vec4 offsetTex = texture(DiffuseSampler, offsetCoord);
            if (offsetTex.a > 0.0)
            {
                float dist = length(offset);
                minDist = min(minDist, dist);
                color = offsetTex;

                if (minDist <= 0.8)
                {
                    return vec4(color.rgb, minDist);
                }
            }
        }
    }

    return vec4(color.rgb, minDist);
}

vec4 computeInnerEdgeDistance(vec2 coords)
{
    vec4 color = vec4(0.0f);

    if (fastOutline != 1)
    {
        float closest = radius * 2.0f + 2.0f;
        for (float x = -radius; x <= radius; x++)
        {
            for (float y = -radius; y <= radius; y++)
            {
                vec4 currentColor = texture(DiffuseSampler, texCoord + vec2(texelSize.x * x, texelSize.y * y));
                if (currentColor.a <= 0)
                {
                    float currentDist = sqrt(x * x + y * y);
                    if (currentDist < closest)
                    {
                        closest = currentDist;
                        color = currentColor;
                    }
                }
            }
        }

        return vec4(color.rgb, closest);
    }

    float minDist = radius * 2.0f;
    float stepSize = radius / float(steps);
    for (float r = stepSize; r < radius; r += stepSize)
    {
        for (int i = 0; i < samples; ++i)
        {
            float angle = float(i) * TWO_PI / float(samples);
            vec2 offset = vec2(cos(angle), sin(angle)) * r;
            vec2 offsetCoord = coords + offset * texelSize;

            vec4 offsetTex = texture(DiffuseSampler, offsetCoord);
            if (offsetTex.a <= 0)
            {
                float dist = length(offset);
                minDist = min(minDist, dist);
                color = offsetTex;

                if (minDist <= radius)
                {
                    return vec4(color.rgb, minDist);
                }
            }
        }
    }

    return vec4(color.rgb, minDist);
}

vec4 computeEdgeDistance(vec2 coords)
{
    vec4 color = vec4(0.0f);

    if (fastOutline != 1)
    {
        float closest = radius * 2.0f + 2.0f;
        for (float x = -radius; x <= radius; x++)
        {
            for (float y = -radius; y <= radius; y++)
            {
                vec4 currentColor = texture(DiffuseSampler, texCoord + vec2(texelSize.x * x, texelSize.y * y));
                if (currentColor.a > 0)
                {
                    float currentDist = sqrt(x * x + y * y);
                    if (currentDist < closest)
                    {
                        closest = currentDist;
                        color = currentColor;
                    }
                }
            }
        }

        return vec4(color.rgb, closest);
    }

    float minDist = radius * 2.0f;
    float stepSize = radius / float(steps);
    for (float r = stepSize; r < radius; r += stepSize)
    {
        for (int i = 0; i < samples; ++i)
        {
            float angle = float(i) * TWO_PI / float(samples);
            vec2 offset = vec2(cos(angle), sin(angle)) * r;
            vec2 offsetCoord = coords + offset * texelSize;

            vec4 offsetTex = texture(DiffuseSampler, offsetCoord);
            if (offsetTex.a > 0.0)
            {
                float dist = length(offset);
                minDist = min(minDist, dist);
                color = offsetTex;

                if (minDist <= radius)
                {
                    return vec4(color.rgb, minDist);
                }
            }
        }
    }

    return vec4(color.rgb, minDist);
}

vec3 hsv(float h,float s,float v) {
    return mix(
        vec3(1.)  ,
        clamp( (  abs(  fract(  h  +  vec3(3., 2., 1.)  /  3.  )  *  6.  -  3.)-1.),  0.  ,  1.),
        s
    )  *  v;
}

vec3 rainbowFunc(vec2 uv, float time, float saturation, float brightness) {
    float x = uv.x + uv.y;
    float centerPos = x - 0.5;
    return hsv(time - centerPos, saturation, brightness);
}

void main()
{
    vec4 centerTex = texture(DiffuseSampler, texCoord);

    vec3 colorFill = color.rgb;
    float alpha = color.a;
    if (mode == 0) {
        if (sobel != 0)
        {
            colorFill = centerTex.rgb;
        }
    } else if (mode == 1) {
        if (sobel != 0)
        {
            colorFill = centerTex.rgb;
        }
        float distance = sqrt(gl_FragCoord.x * gl_FragCoord.x + gl_FragCoord.y * gl_FragCoord.y) + time;
        distance = distance / factor / 100;
        distance = ((sin(distance) + 1.0) / 2.0);
        float j = 1.0 - distance;
        float r = colorFill.r * distance + color2.r * j;
        float g = colorFill.g * distance + color2.g * j;
        float b = colorFill.b * distance + color2.b * j;
        float a = color.a * distance + color2.a * j;
        colorFill = vec3(r, g, b);
        alpha = a;
    } else if (mode == 2) {
        if (sobel != 0)
        {
            colorFill = centerTex.rgb;
        }
        vec2 uv = (2.0 * gl_FragCoord.xy - resolution.xy) / min(resolution.x, resolution.y);
        for (float i = 1.0; i < 10.0; i++)
        {
            uv.x += 0.6 / i * cos(i * 2.5 * uv.y + time / 100);
            uv.y += 0.6 / i * cos(i * 1.5 * uv.x + time / 100);
        }

        colorFill = vec3(colorFill.r / abs(sin(time / 100 - uv.y - uv.x)), colorFill.g / abs(sin(time / 100 - uv.y - uv.x)), colorFill.b / abs(sin(time / 100 - uv.y - uv.x)));
    } else if (mode == 3) {
        vec2 uv = gl_FragCoord.xy / resolution.xy / factor;
        colorFill = rainbowFunc(uv, time / 500, saturation, brightness);
    }

    if (image == 1) {
        vec4 textureFill = texture(ImageSampler, texCoord);
        vec3 color1 = textureFill.rgb;
        if (mixColor != 0)
        {
            color1 = mix(textureFill.rgb, colorFill.rgb, mixFactor);
        }
        colorFill = vec3(color1);
    }

    if (centerTex.a > 0.0) {
        vec2 pixelCoord = mod(gl_FragCoord.xy, float(dotRadius));
        if (dots != 0 && pixelCoord.x <= 1.0f && pixelCoord.y <= 1.0f) {
            fragColor = vec4(colorFill, 1.0f);
        } else {
            if (glow != 0 && inner != 0)
            {
                vec4 edgeDist = computeInnerEdgeDistance(texCoord);
                if (radius > 0.0f && edgeDist.a <= radius)
                {
                    float alpha2 = edgeDist.a / radius;
                    float transform = 1.0f - pow(alpha2, glowRadius);
                    fragColor = vec4(colorFill.rgb, min(transform + alpha, 1));
                } else {
                    fragColor = vec4(colorFill, alpha);
                }
            } else {
                fragColor = vec4(colorFill, alpha);
            }
        }
    } else {
        vec4 edgeDist = computeEdgeDistance(texCoord);
        vec3 colorOutline = color.rgb;
        if (sobel != 0)
        {
            colorOutline = edgeDist.rgb;
        }
        if (syncColor == 1 && mode != 0) {
            colorOutline = colorFill;
        }
        if (radius > 0.0f && edgeDist.a <= radius)
        {
            if (glow != 0)
            {
                vec4 outline = outline(texCoord);
                if (outline.a <= 0.8) {
                    fragColor = vec4(colorOutline.rgb, 1.0f);
                } else {
                    float alpha = edgeDist.a / radius;
                    float transform = 1.0f - pow(alpha, glowRadius);
                    fragColor = vec4(colorOutline.rgb, transform);
                }
            }
            else
            {
                fragColor = vec4(colorOutline.rgb, 1.0f);
            }
        }
        else
        {
            fragColor = vec4(0.0f);
        }
    }
}
