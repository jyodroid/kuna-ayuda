package com.jyodroid.kunasismoayuda.core.domain.model

/**
 * A supported country. The client uses [code] to ask the server for that country's quake feed
 * (`GET /api/quakes?country=CO`), shelters, and aid board, and uses [centerLat]/[centerLon]/
 * [defaultZoom] to frame the map when there are no affected help points to center on.
 *
 * The earthquake bounding box lives on the server (`CountryBBoxes`); the per-country city lists used
 * for affected-place logic live in [CountryRegions]. Keep the two in sync when adding a country.
 */
enum class Country(
    val code: String,
    val displayNameEs: String,
    val displayNameEn: String,
    val flag: String,
    val centerLat: Double,
    val centerLon: Double,
    val defaultZoom: Double,
    /**
     * True for countries without local moderators yet ("trial" countries): shown with an "En prueba"/
     * "Trial" label and a notice on the community lists that reviewing posts may be slower. Colombia is
     * the focus country. Required on every entry, so a new country has to choose explicitly.
     */
    val beta: Boolean,
) {
    COLOMBIA("CO", "Colombia", "Colombia", "🇨🇴", 4.6, -74.1, 5.0, beta = false),
    INDONESIA("ID", "Indonesia", "Indonesia", "🇮🇩", -2.5, 118.0, 4.0, beta = true),
    SPAIN("ES", "España", "Spain", "🇪🇸", 40.0, -3.7, 5.0, beta = true),
    ITALY("IT", "Italia", "Italy", "🇮🇹", 42.5, 12.5, 5.0, beta = true),
    PERU("PE", "Perú", "Peru", "🇵🇪", -9.2, -75.0, 5.0, beta = true);

    companion object {
        val DEFAULT: Country = COLOMBIA

        /** Resolve a stored/serialized code back to a [Country], defaulting when unknown/null. */
        fun fromCode(code: String?): Country =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: DEFAULT

        /**
         * Order for the first-run picker: the focus country ([DEFAULT], which has moderators) always
         * leads, then the device-suggested country, then the rest in declaration order — no duplicates.
         */
        fun pickerOrder(suggested: Country?): List<Country> =
            (listOf(DEFAULT) + listOfNotNull(suggested) + entries).distinct()
    }
}
