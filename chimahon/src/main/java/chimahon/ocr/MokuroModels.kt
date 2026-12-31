package chimahon.ocr

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlin.math.roundToInt

@Serializable
data class MokuroVolume(
    val version: String = "",
    val title: String = "",
    @SerialName("title_uuid") val titleUuid: String = "",
    val volume: String = "",
    @SerialName("volume_uuid") val volumeUuid: String = "",
    val pages: List<MokuroPage>,
)

@Serializable
data class MokuroPage(
    val version: String = "0.2.0",
    @SerialName("img_path") val imgPath: String,
    @SerialName("img_width") val imgWidth: Int,
    @SerialName("img_height") val imgHeight: Int,
    val blocks: List<MokuroBlock>,
)

@Serializable
data class MokuroBlock(
    val box: List<Float>,
    val vertical: Boolean,
    @SerialName("font_size")
    @Serializable(with = MokuroFontSizeSerializer::class)
    val fontSize: Int = 16,
    val lines: List<String>,
    @SerialName("lines_coords") val linesCoords: List<List<List<Float>>> = emptyList(),
)

// Some Mokuro producers emit fractional sizes. Keep integer output for exported volumes.
private object MokuroFontSizeSerializer : KSerializer<Int> {
    override val descriptor = Int.serializer().descriptor

    override fun deserialize(decoder: Decoder): Int = decoder.decodeDouble().roundToInt()

    override fun serialize(encoder: Encoder, value: Int) = encoder.encodeInt(value)
}
