package com.escanerdocs.app.data

/** Filtros disponibles para cada página. */
enum class ScanFilter(val label: String) {
    ORIGINAL("Original"),
    ENHANCED("Mejorado"),
    GRAYSCALE("Grises"),
    BLACK_WHITE("Blanco y negro"),
    LIGHTEN("Aclarar");

    companion object {
        fun fromName(name: String?): ScanFilter =
            entries.firstOrNull { it.name == name } ?: ENHANCED
    }
}

/**
 * Cuatro esquinas del documento en coordenadas normalizadas (0..1) sobre la imagen original,
 * en orden: arriba-izquierda, arriba-derecha, abajo-derecha, abajo-izquierda.
 */
data class Quad(val points: FloatArray) {
    init {
        require(points.size == 8) { "Un Quad necesita 8 valores" }
    }

    fun x(i: Int) = points[i * 2]
    fun y(i: Int) = points[i * 2 + 1]

    fun withPoint(i: Int, x: Float, y: Float): Quad {
        val copy = points.copyOf()
        copy[i * 2] = x.coerceIn(0f, 1f)
        copy[i * 2 + 1] = y.coerceIn(0f, 1f)
        return Quad(copy)
    }

    val isFullImage: Boolean
        get() = FULL.points.indices.all { kotlin.math.abs(points[it] - FULL.points[it]) < 0.001f }

    override fun equals(other: Any?): Boolean = other is Quad && other.points.contentEquals(points)
    override fun hashCode(): Int = points.contentHashCode()

    companion object {
        val FULL = Quad(floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f))

        /** Rectángulo con un pequeño margen, útil cuando no se detecta el documento. */
        fun inset(margin: Float = 0.05f) = Quad(
            floatArrayOf(
                margin, margin, 1 - margin, margin,
                1 - margin, 1 - margin, margin, 1 - margin
            )
        )
    }
}

data class ScanPage(
    val id: String,
    val quad: Quad = Quad.FULL,
    /** Rotación en grados, múltiplo de 90. */
    val rotation: Int = 0,
    val filter: ScanFilter = ScanFilter.ENHANCED,
    /** Intensidad del filtro, de 0 a 100 %. */
    val strength: Int = 100,
    /** Cambia cada vez que se editan los parámetros, para invalidar la caché de imágenes. */
    val revision: Long = System.currentTimeMillis()
)

data class ScanDocument(
    val id: String,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
    val pages: List<ScanPage>
)

enum class ExportFormat(val label: String, val extension: String, val mime: String) {
    PDF("PDF", "pdf", "application/pdf"),
    JPG("JPG", "jpg", "image/jpeg"),
    PNG("PNG", "png", "image/png");

    companion object {
        fun fromName(name: String?) = entries.firstOrNull { it.name == name } ?: PDF
    }
}

enum class PdfPageSize(val label: String, val widthPt: Int, val heightPt: Int) {
    A4("A4", 595, 842),
    LETTER("Carta", 612, 792),
    LEGAL("Oficio", 612, 1008),
    FIT("Ajustar a la imagen", 0, 0);

    companion object {
        fun fromName(name: String?) = entries.firstOrNull { it.name == name } ?: A4
    }
}

enum class ExportQuality(val label: String, val maxSide: Int, val jpegQuality: Int) {
    HIGH("Alta", 3000, 92),
    MEDIUM("Media", 2000, 82),
    LOW("Baja (archivo liviano)", 1300, 70);

    companion object {
        fun fromName(name: String?) = entries.firstOrNull { it.name == name } ?: MEDIUM
    }
}
