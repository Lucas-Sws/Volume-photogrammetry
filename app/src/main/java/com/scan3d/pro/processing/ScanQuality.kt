package com.scan3d.pro.processing

/**
 * Préréglages de qualité.
 * @param voxel taille du voxel de sous-échantillonnage (m)
 * @param sorK nombre de voisins pour le Statistical Outlier Removal
 * @param sorStd seuil = moyenne + sorStd * écart-type de la distance moyenne aux voisins
 * @param normalK nombre de voisins pour l'estimation PCA des normales
 */
enum class ScanQuality(
    val label: String,
    val voxel: Float,
    val sorK: Int,
    val sorStd: Float,
    val normalK: Int,
) {
    HIGH("Haute", 0.005f, 20, 1.5f, 24),
    MEDIUM("Moyenne", 0.010f, 16, 2.0f, 20),
    FAST("Rapide", 0.020f, 12, 2.5f, 16),
}
