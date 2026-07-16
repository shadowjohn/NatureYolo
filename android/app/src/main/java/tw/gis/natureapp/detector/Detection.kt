package tw.gis.natureapp.detector

data class Detection(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val classIndex: Int,
    val confidence: Float,
)
