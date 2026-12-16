package dev.nebulauncher.widgets.lang

interface MeshKernel {
    fun cornerNormals(
        points: FloatArray,
        tris: IntArray,
        faceNormals: FloatArray,
        areas: FloatArray,
        out: FloatArray,
    ): Boolean

    fun bsp(
        points: FloatArray,
        tris: IntArray,
        uvs: FloatArray?,
        faceNormals: FloatArray,
        radius: Float,
        limit: Int,
    ): BspParts?

    fun scanObj(text: String): ObjParts?
}

object MeshKernels {
    @Volatile
    var kernel: MeshKernel? = null
}

class BspParts(
    val planes: FloatArray,
    val nodes: IntArray,
    val points: FloatArray,
    val uvs: FloatArray?,
    val src: IntArray,
) {
    companion object {
        val NONE = BspParts(FloatArray(0), IntArray(0), FloatArray(0), null, IntArray(0))
    }
}

class ObjParts(
    val points: FloatArray,
    val vt: FloatArray,
    val faceStart: IntArray,
    val corners: IntArray,
    val cornerTex: IntArray,
    val faceTex: BooleanArray,
    val faceMaterial: IntArray,
    val materials: Array<String>,
    val smooth: Boolean,
)
