package app.lifedata.core

/**
 * Maps an OpenStreetMap place type (from a reverse-geocode) to a category path,
 * e.g. shop=supermarket -> [Shopping, Supermarkets]. Returns null when the type says
 * nothing useful (a house, a road), so the place stays in "Other" for you to file.
 */
object OsmCategories {
    fun pathFor(osmClass: String?, osmType: String?): List<String>? {
        val c = osmClass?.lowercase() ?: return null
        val t = osmType?.lowercase().orEmpty()
        return when (c) {
            "shop" -> when (t) {
                "supermarket", "convenience", "grocery", "greengrocer", "butcher", "bakery" -> listOf("Shopping", "Supermarkets")
                "hardware", "doityourself", "trade", "garden_centre" -> listOf("Shopping", "Hardware")
                "chemist" -> listOf("Shopping", "Pharmacy")
                "mall", "department_store" -> listOf("Shopping", "Malls")
                else -> listOf("Shopping")
            }
            "amenity" -> when (t) {
                "cafe", "restaurant", "fast_food", "food_court", "ice_cream" -> listOf("Social", "Eating out")
                "bar", "pub", "nightclub", "biergarten" -> listOf("Social", "Bars")
                "cinema", "theatre", "arts_centre" -> listOf("Social", "Entertainment")
                "pharmacy" -> listOf("Shopping", "Pharmacy")
                "fuel", "charging_station" -> listOf("Travel", "Fuel")
                "parking", "bus_station", "ferry_terminal" -> listOf("Travel")
                "doctors", "dentist", "clinic", "hospital", "veterinary" -> listOf("Other", "Health")
                "place_of_worship" -> listOf("Other", "Worship")
                "library" -> listOf("Other")
                else -> null
            }
            "leisure" -> when (t) {
                "fitness_centre", "sports_centre", "swimming_pool", "stadium", "pitch", "golf_course", "track" -> listOf("Exercise")
                "park", "nature_reserve", "garden", "playground" -> listOf("Exercise", "Outdoors")
                else -> null
            }
            "tourism" -> listOf("Social", "Outings")
            "aeroway" -> listOf("Travel")
            "railway" -> listOf("Travel")
            "natural" -> when (t) {
                "beach" -> listOf("Exercise", "Outdoors")
                else -> null
            }
            else -> null
        }
    }
}
