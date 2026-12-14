package com.example

import com.example.engine.ShaderProgram
import org.junit.Assert.assertTrue
import org.junit.Test

class ShaderAuditTest {

    private fun auditPair(name: String, vs: String, fs: String) {
        assertTrue("$name FS must specify precision mediump float", fs.contains("precision mediump float;"))

        // Verify every varying declared in FS exists in VS with matching name
        val varyingRegex = Regex("""varying\s+(?:lowp|mediump|highp)?\s*(float|vec2|vec3|vec4)\s+(\w+)\s*;""")
        val vsVaryings = varyingRegex.findAll(vs).associate { it.groupValues[2] to it.groupValues[1] }
        val fsVaryings = varyingRegex.findAll(fs).associate { it.groupValues[2] to it.groupValues[1] }
        for ((vName, fsType) in fsVaryings) {
            assertTrue("$name FS varying '$vName' missing from VS", vsVaryings.containsKey(vName))
            assertTrue("$name varying '$vName' type mismatch (VS=${vsVaryings[vName]} FS=$fsType)", vsVaryings[vName] == fsType)
        }

        // Verify every uniform shared between VS and FS has matching effective precision (GLES 1.00 link rule!)
        val uniformRegex = Regex("""uniform\s+(lowp|mediump|highp)?\s*(float|vec2|vec3|vec4|mat2|mat3|mat4)\s+(\w+)""")
        val vsDefaultPrec = if (vs.contains("precision mediump float;") && !vs.contains("GL_FRAGMENT_PRECISION_HIGH")) "mediump" else "highp"
        val fsDefaultPrec = if (fs.contains("GL_FRAGMENT_PRECISION_HIGH")) "highp" else "mediump"
        val vsUniforms = uniformRegex.findAll(vs).associate {
            it.groupValues[3] to (it.groupValues[1].ifEmpty { vsDefaultPrec })
        }
        val fsUniforms = uniformRegex.findAll(fs).associate {
            it.groupValues[3] to (it.groupValues[1].ifEmpty { fsDefaultPrec })
        }
        for ((uName, fsPrec) in fsUniforms) {
            val vsPrec = vsUniforms[uName] ?: continue
            assertTrue(
                "$name shared uniform '$uName' precision mismatch (VS=$vsPrec FS=$fsPrec) fails strict GLES 2.0 link",
                vsPrec == fsPrec
            )
        }

        // Verify no invalid literal smoothstep(a, b, x) where a >= b (UB in GLSL ES 1.00)
        val smoothRegex = Regex("""smoothstep\(\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*,""")
        for ((stage, src) in listOf("VS" to vs, "FS" to fs)) {
            for (m in smoothRegex.findAll(src)) {
                val a = m.groupValues[1].toFloat()
                val b = m.groupValues[2].toFloat()
                assertTrue("$name $stage invalid smoothstep($a, $b, ...) with a >= b", a < b)
            }
        }
    }

    @Test
    fun allLauncherAndEngineShaders_passStaticGlslAudit() {
        auditPair("HERO_SPHERE", ShaderProgram.HERO_SPHERE_VERTEX_SHADER, ShaderProgram.HERO_SPHERE_FRAGMENT_SHADER)
        auditPair("SWARM_SPHERE", ShaderProgram.SWARM_SPHERE_VERTEX_SHADER, ShaderProgram.SWARM_SPHERE_FRAGMENT_SHADER)
        auditPair("VITA_BG", ShaderProgram.VITA_BACKGROUND_VERTEX_SHADER, ShaderProgram.VITA_BACKGROUND_FRAGMENT_SHADER)
        auditPair("VITA_SPARKLE", ShaderProgram.VITA_SPARKLE_VERTEX_SHADER, ShaderProgram.VITA_SPARKLE_FRAGMENT_SHADER)
        auditPair("VITA_ORB", ShaderProgram.VITA_ORB_VERTEX_SHADER, ShaderProgram.VITA_ORB_FRAGMENT_SHADER)
        auditPair("GOOEY_CHROME", ShaderProgram.GOOEY_CHROME_VERTEX_SHADER, ShaderProgram.GOOEY_CHROME_FRAGMENT_SHADER)
        auditPair("GL_QUAD", ShaderProgram.GL_QUAD_VERTEX_SHADER, ShaderProgram.GL_QUAD_FRAGMENT_SHADER)
        auditPair("POOL_TABLE", ShaderProgram.POOL_TABLE_VERTEX_SHADER, ShaderProgram.POOL_TABLE_FRAGMENT_SHADER)
        auditPair("VITA_3D_CHROME", ShaderProgram.VITA_3D_CHROME_VERTEX_SHADER, ShaderProgram.VITA_3D_CHROME_FRAGMENT_SHADER)
    }
}
