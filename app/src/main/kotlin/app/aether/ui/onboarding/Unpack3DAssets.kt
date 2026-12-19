package app.aether.ui.onboarding

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Loads Tripo Studio HD v2.5 3D meshes packed into compact little-endian `M3D1` binary assets
 * (`app/src/main/assets/unpack/`):
 *   - 4-byte ASCII magic: `"M3D1"`
 *   - uint32 vertexCount, uint32 indexCount, uint32 supportCount, float32 seamY
 *   - float32[vertexCount * 8] interleaved (px, py, pz, nx, ny, nz, u, v)
 *   - uint16[indexCount] triangle indices
 *   - float32[supportCount * 3] extremal support points for exact floor-bounce collision
 */
internal object Unpack3DAssets {
    private const val MAGIC = 0x3144334D // "M3D1" little-endian
    private const val HEADER_BYTES = 20

    internal class PackedMesh(
        val vertices: FloatArray,
        val indicesShort: ShortArray,
        val supportPoints: FloatArray,
        val seamY: Float,
    )

    internal class Bundle(
        val pouchBody: PackedMesh?,
        val pouchStrip: PackedMesh?,
        val pouchTex: Bitmap?,
        val earphones: PackedMesh,
        val earphonesTex: Bitmap,
        val logo: PackedMesh,
        val logoTex: Bitmap,
    ) {
        fun recycleBitmaps() {
            pouchTex?.takeIf { !it.isRecycled }?.recycle()
            if (!earphonesTex.isRecycled) earphonesTex.recycle()
            if (!logoTex.isRecycled) logoTex.recycle()
        }
    }

    /** Decodes raw `M3D1` bytes (JVM-testable with no Android dependencies). */
    fun decodeM3d(bytes: ByteArray): PackedMesh {
        require(bytes.size >= HEADER_BYTES) { "M3D1 truncated header (${bytes.size} bytes)" }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = buf.int
        require(magic == MAGIC) { "Unexpected M3D magic: 0x${magic.toString(16)}" }
        val vertexCount = buf.int
        val indexCount = buf.int
        val supportCount = buf.int
        val seamY = buf.float
        require(vertexCount in 1..65535) { "Invalid vertexCount: $vertexCount" }
        require(indexCount >= 3 && indexCount % 3 == 0) { "Invalid indexCount: $indexCount" }
        require(supportCount in 0..1024) { "Invalid supportCount: $supportCount" }

        val vFloats = vertexCount * Unpack3DMesh.STRIDE
        val sFloats = supportCount * 3
        val expectedBytes = HEADER_BYTES + vFloats * 4 + indexCount * 2 + sFloats * 4
        require(bytes.size == expectedBytes) {
            "M3D1 size mismatch: expected $expectedBytes bytes, got ${bytes.size}"
        }

        val vertices = FloatArray(vFloats)
        buf.asFloatBuffer().get(vertices)
        buf.position(buf.position() + vFloats * 4)

        val indicesShort = ShortArray(indexCount)
        buf.asShortBuffer().get(indicesShort)
        buf.position(buf.position() + indexCount * 2)

        val supportPoints = FloatArray(sFloats)
        if (sFloats > 0) {
            buf.asFloatBuffer().get(supportPoints)
        }
        return PackedMesh(vertices, indicesShort, supportPoints, seamY)
    }

    fun loadBundle(context: Context, loadPouch: Boolean): Bundle {
        val am = context.assets
        fun readMesh(name: String): PackedMesh =
            am.open("unpack/$name").use { decodeM3d(it.readBytes()) }

        fun readTex(name: String): Bitmap =
            am.open("unpack/$name").use { stream ->
                BitmapFactory.decodeStream(stream, null, BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }) ?: error("Failed to decode unpack/$name")
            }

        val pouchBody = if (loadPouch) readMesh("pouch_body.m3d") else null
        val pouchStrip = if (loadPouch) readMesh("pouch_strip.m3d") else null
        val pouchTex = if (loadPouch) readTex("pouch_tex.jpg") else null
        val earphones = readMesh("earphones.m3d")
        val earphonesTex = readTex("earphones_tex.jpg")
        val logo = readMesh("logo.m3d")
        val logoTex = readTex("logo_tex.jpg")
        return Bundle(pouchBody, pouchStrip, pouchTex, earphones, earphonesTex, logo, logoTex)
    }
}
