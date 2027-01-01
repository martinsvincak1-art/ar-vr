package dev.handar

object Shaders {
    private const val PRECISION =
        "#ifdef GL_FRAGMENT_PRECISION_HIGH\nprecision highp float;\n#else\nprecision mediump float;\n#endif\n"

    const val CAMERA_VS = """
        attribute vec2 aPos;
        uniform vec2 uScale;
        varying vec2 vUv;
        void main() {
            vUv = vec2(aPos.x + 0.5, 0.5 - aPos.y);
            gl_Position = vec4(aPos * 2.0 * uScale, 0.0, 1.0);
        }
    """

    const val CAMERA_FS = PRECISION + """
        uniform sampler2D uSampler;
        varying vec2 vUv;
        void main() { gl_FragColor = vec4(texture2D(uSampler, vUv).rgb, 1.0); }
    """

    const val PANEL_VS = """
        attribute vec2 aPos;
        uniform mat4 uMvp;
        uniform mat4 uTex;
        uniform vec2 uSize;
        varying vec2 vUv;
        varying vec2 vLocal;
        void main() {
            vLocal = aPos * uSize;
            vUv = (uTex * vec4(aPos + 0.5, 0.0, 1.0)).xy;
            gl_Position = uMvp * vec4(aPos, 0.0, 1.0);
        }
    """

    private const val ROUNDED = """
        uniform vec2 uBox;
        uniform float uRadius;
        varying vec2 vLocal;
        float rounded() {
            vec2 q = abs(vLocal) - uBox * 0.5 + uRadius;
            return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - uRadius;
        }
    """

    const val WINDOW_FS = "#extension GL_OES_EGL_image_external : require\n" + PRECISION + ROUNDED + """
        uniform samplerExternalOES uSampler;
        varying vec2 vUv;
        void main() {
            float d = rounded();
            vec3 color = texture2D(uSampler, vUv).rgb;
            float rim = 1.0 - smoothstep(0.0, 0.006, abs(d + 0.004));
            color = mix(color, vec3(0.90, 0.93, 1.0), rim * 0.7);
            gl_FragColor = vec4(color, 1.0 - smoothstep(-0.002, 0.002, d));
        }
    """

    const val SHADOW_FS = PRECISION + ROUNDED + """
        void main() {
            gl_FragColor = vec4(0.04, 0.06, 0.12, 0.5 * (1.0 - smoothstep(-0.02, 0.08, rounded())));
        }
    """

    const val DOT_VS = """
        attribute vec2 aPos;
        uniform float uSize;
        void main() {
            gl_Position = vec4(aPos, 0.0, 1.0);
            gl_PointSize = uSize;
        }
    """

    // uShape: 0 = line, 1 = soft dot, 2 = ring
    const val DOT_FS = PRECISION + """
        uniform vec4 uColor;
        uniform float uShape;
        void main() {
            float a = 1.0;
            if (uShape > 1.5) {
                float r = length(gl_PointCoord - 0.5);
                a = smoothstep(0.28, 0.34, r) * (1.0 - smoothstep(0.43, 0.5, r));
            } else if (uShape > 0.5) {
                a = 1.0 - smoothstep(0.15, 0.5, length(gl_PointCoord - 0.5));
            }
            gl_FragColor = vec4(uColor.rgb, uColor.a * a);
        }
    """

    const val LENS_VS = """
        attribute vec2 aPos;
        varying vec2 vNdc;
        void main() {
            vNdc = aPos * 2.0;
            gl_Position = vec4(vNdc, 0.0, 1.0);
        }
    """

    // Barrel pre-distortion. 0.18 and 0.06 are the k1 and k2 to tune for your lenses.
    const val LENS_FS = PRECISION + """
        uniform sampler2D uSampler;
        uniform float uCenter;
        varying vec2 vNdc;
        void main() {
            vec2 p = vNdc - vec2(uCenter, 0.0);
            float r2 = dot(p, p);
            vec2 uv = p * (1.0 + 0.18 * r2 + 0.06 * r2 * r2) * 0.5 + 0.5;
            vec2 inside = step(vec2(0.0), uv) * step(uv, vec2(1.0));
            gl_FragColor = vec4(texture2D(uSampler, uv).rgb * inside.x * inside.y, 1.0);
        }
    """
}
