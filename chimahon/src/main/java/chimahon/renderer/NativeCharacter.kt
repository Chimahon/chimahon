package chimahon.renderer

/**
 * One character of a text that the native code laid out.
 *
 * @param offset where it is in the text, in the units of its source
 * @param mark where the text does not go on from the character before, as each source defines it
 */
class NativeCharacter private constructor(flat: FloatArray, base: Int) {
    val offset = flat[base].toInt()
    val codePoint = flat[base + 1].toInt()
    val mark = flat[base + 2].toInt()
    val x = flat[base + 3]
    val y = flat[base + 4]
    val width = flat[base + 5]
    val height = flat[base + 6]

    companion object {
        private const val STRIDE = 7

        fun read(flat: FloatArray) = List(flat.size / STRIDE) { NativeCharacter(flat, it * STRIDE) }
    }
}
