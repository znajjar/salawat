package com.salawat.app.data

import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs

data class WorldCity(
    val id: String,
    val name: String,
    val country: String,
    val latitude: Double,
    val longitude: Double,
    val timezone: String
) {
    val displayName: String
        get() = if (country.isNotBlank()) "$name, $country" else name

    val suggestedMethod: CalculationMethodOption
        get() = when (country) {
            "Jordan" -> CalculationMethodOption.JORDAN_AWQAF
            "Saudi Arabia" -> CalculationMethodOption.UMM_AL_QURA
            "Egypt" -> CalculationMethodOption.EGYPTIAN
            "UAE" -> CalculationMethodOption.DUBAI
            "Qatar" -> CalculationMethodOption.QATAR
            "Kuwait" -> CalculationMethodOption.KUWAIT
            "Pakistan", "Bangladesh", "India", "Afghanistan" -> CalculationMethodOption.KARACHI
            "Singapore", "Malaysia", "Indonesia" -> CalculationMethodOption.SINGAPORE
            "Iran" -> CalculationMethodOption.TEHRAN
            "Turkey" -> CalculationMethodOption.TURKEY
            "USA", "Canada" -> CalculationMethodOption.NORTH_AMERICA
            else -> CalculationMethodOption.MUSLIM_WORLD_LEAGUE
        }

    fun formatCoordinates(): String = formatCoords(latitude, longitude)

    fun formatUtcOffset(now: Instant = Instant.now()): String = formatZoneUtcOffset(timezone, now)
}

fun formatCoords(latitude: Double, longitude: Double): String {
    val ns = if (latitude >= 0.0) "N" else "S"
    val ew = if (longitude >= 0.0) "E" else "W"
    return String.format(
        Locale.US,
        "%.2f°%s, %.2f°%s",
        abs(latitude),
        ns,
        abs(longitude),
        ew
    )
}

fun formatZoneUtcOffset(zoneId: String, now: Instant = Instant.now()): String {
    return try {
        val sec = ZoneId.of(zoneId).rules.getOffset(now).totalSeconds
        val sign = if (sec >= 0) "+" else "-"
        val absSec = abs(sec)
        val hours = absSec / 3600
        val mins = (absSec % 3600) / 60
        if (mins == 0) {
            "UTC$sign$hours"
        } else {
            String.format(Locale.US, "UTC%s%d:%02d", sign, hours, mins)
        }
    } catch (_: Exception) {
        zoneId
    }
}

fun formatZoneSummary(zoneId: String, now: Instant = Instant.now()): String {
    return try {
        val offset = formatZoneUtcOffset(zoneId, now)
        "$zoneId ($offset)"
    } catch (_: Exception) {
        zoneId
    }
}

/**
 * Curated offline directory of major cities worldwide (ported from Falak's WorldCities.kt).
 */
object WorldCities {
    val DEFAULT: WorldCity = WorldCity(
        id = "amman",
        name = "Amman",
        country = "Jordan",
        latitude = 31.9500,
        longitude = 35.9450,
        timezone = "Asia/Amman"
    )

    val ALL: List<WorldCity> = listOf(
        // Jordan & Levant
        DEFAULT,
        WorldCity("irbid", "Irbid", "Jordan", 32.5568, 35.8469, "Asia/Amman"),
        WorldCity("zarqa", "Zarqa", "Jordan", 32.0728, 36.0880, "Asia/Amman"),
        WorldCity("aqaba", "Aqaba", "Jordan", 29.5321, 35.0063, "Asia/Amman"),
        WorldCity("jerusalem", "Jerusalem", "Palestine", 31.7683, 35.2137, "Asia/Jerusalem"),
        WorldCity("ramallah", "Ramallah", "Palestine", 31.9038, 35.2034, "Asia/Hebron"),
        WorldCity("gaza", "Gaza", "Palestine", 31.5017, 34.4668, "Asia/Gaza"),
        WorldCity("beirut", "Beirut", "Lebanon", 33.8938, 35.5018, "Asia/Beirut"),
        WorldCity("damascus", "Damascus", "Syria", 33.5138, 36.2765, "Asia/Damascus"),
        WorldCity("aleppo", "Aleppo", "Syria", 36.2021, 37.1343, "Asia/Damascus"),
        WorldCity("baghdad", "Baghdad", "Iraq", 33.3152, 44.3661, "Asia/Baghdad"),
        WorldCity("erbil", "Erbil", "Iraq", 36.1911, 44.0092, "Asia/Baghdad"),

        // Arabian Peninsula
        WorldCity("makkah", "Makkah", "Saudi Arabia", 21.4225, 39.8262, "Asia/Riyadh"),
        WorldCity("madinah", "Madinah", "Saudi Arabia", 24.4672, 39.6111, "Asia/Riyadh"),
        WorldCity("riyadh", "Riyadh", "Saudi Arabia", 24.7136, 46.6753, "Asia/Riyadh"),
        WorldCity("jeddah", "Jeddah", "Saudi Arabia", 21.4858, 39.1925, "Asia/Riyadh"),
        WorldCity("dammam", "Dammam", "Saudi Arabia", 26.4207, 50.0888, "Asia/Riyadh"),
        WorldCity("dubai", "Dubai", "UAE", 25.2048, 55.2708, "Asia/Dubai"),
        WorldCity("abu_dhabi", "Abu Dhabi", "UAE", 24.4539, 54.3773, "Asia/Dubai"),
        WorldCity("sharjah", "Sharjah", "UAE", 25.3463, 55.4209, "Asia/Dubai"),
        WorldCity("doha", "Doha", "Qatar", 25.2854, 51.5310, "Asia/Qatar"),
        WorldCity("kuwait_city", "Kuwait City", "Kuwait", 29.3759, 47.9774, "Asia/Kuwait"),
        WorldCity("manama", "Manama", "Bahrain", 26.2285, 50.5860, "Asia/Bahrain"),
        WorldCity("muscat", "Muscat", "Oman", 23.5880, 58.3829, "Asia/Muscat"),
        WorldCity("sanaa", "Sanaa", "Yemen", 15.3694, 44.1910, "Asia/Aden"),

        // North Africa
        WorldCity("cairo", "Cairo", "Egypt", 30.0444, 31.2357, "Africa/Cairo"),
        WorldCity("alexandria", "Alexandria", "Egypt", 31.2001, 29.9187, "Africa/Cairo"),
        WorldCity("tripoli", "Tripoli", "Libya", 32.8872, 13.1913, "Africa/Tripoli"),
        WorldCity("tunis", "Tunis", "Tunisia", 36.8065, 10.1815, "Africa/Tunis"),
        WorldCity("algiers", "Algiers", "Algeria", 36.7538, 3.0588, "Africa/Algiers"),
        WorldCity("casablanca", "Casablanca", "Morocco", 33.5731, -7.5898, "Africa/Casablanca"),
        WorldCity("rabat", "Rabat", "Morocco", 34.0209, -6.8416, "Africa/Casablanca"),
        WorldCity("marrakech", "Marrakech", "Morocco", 31.6295, -7.9811, "Africa/Casablanca"),
        WorldCity("khartoum", "Khartoum", "Sudan", 15.5007, 32.5599, "Africa/Khartoum"),

        // Sub-Saharan Africa
        WorldCity("lagos", "Lagos", "Nigeria", 6.5244, 3.3792, "Africa/Lagos"),
        WorldCity("abuja", "Abuja", "Nigeria", 9.0765, 7.3986, "Africa/Lagos"),
        WorldCity("dakar", "Dakar", "Senegal", 14.7167, -17.4677, "Africa/Dakar"),
        WorldCity("nairobi", "Nairobi", "Kenya", -1.2921, 36.8219, "Africa/Nairobi"),
        WorldCity("mogadishu", "Mogadishu", "Somalia", 2.0469, 45.3182, "Africa/Mogadishu"),
        WorldCity("addis_ababa", "Addis Ababa", "Ethiopia", 8.9806, 38.7578, "Africa/Addis_Ababa"),
        WorldCity("johannesburg", "Johannesburg", "South Africa", -26.2041, 28.0473, "Africa/Johannesburg"),
        WorldCity("cape_town", "Cape Town", "South Africa", -33.9249, 18.4241, "Africa/Johannesburg"),

        // Turkey, Caucasus & Central Asia
        WorldCity("istanbul", "Istanbul", "Turkey", 41.0082, 28.9784, "Europe/Istanbul"),
        WorldCity("ankara", "Ankara", "Turkey", 39.9334, 32.8597, "Europe/Istanbul"),
        WorldCity("izmir", "Izmir", "Turkey", 38.4237, 27.1428, "Europe/Istanbul"),
        WorldCity("baku", "Baku", "Azerbaijan", 40.4093, 49.8671, "Asia/Baku"),
        WorldCity("tehran", "Tehran", "Iran", 35.6892, 51.3890, "Asia/Tehran"),
        WorldCity("tashkent", "Tashkent", "Uzbekistan", 41.2995, 69.2401, "Asia/Tashkent"),
        WorldCity("almaty", "Almaty", "Kazakhstan", 43.2389, 76.8897, "Asia/Almaty"),

        // South Asia
        WorldCity("islamabad", "Islamabad", "Pakistan", 33.6844, 73.0479, "Asia/Karachi"),
        WorldCity("karachi", "Karachi", "Pakistan", 24.8607, 67.0011, "Asia/Karachi"),
        WorldCity("lahore", "Lahore", "Pakistan", 31.5204, 74.3587, "Asia/Karachi"),
        WorldCity("peshawar", "Peshawar", "Pakistan", 34.0151, 71.5249, "Asia/Karachi"),
        WorldCity("dhaka", "Dhaka", "Bangladesh", 23.8103, 90.4125, "Asia/Dhaka"),
        WorldCity("new_delhi", "New Delhi", "India", 28.6139, 77.2090, "Asia/Kolkata"),
        WorldCity("mumbai", "Mumbai", "India", 19.0760, 72.8777, "Asia/Kolkata"),
        WorldCity("hyderabad", "Hyderabad", "India", 17.3850, 78.4867, "Asia/Kolkata"),
        WorldCity("bengaluru", "Bengaluru", "India", 12.9716, 77.5946, "Asia/Kolkata"),
        WorldCity("kolkata", "Kolkata", "India", 22.5726, 88.3639, "Asia/Kolkata"),
        WorldCity("srinagar", "Srinagar", "India", 34.0837, 74.7973, "Asia/Kolkata"),
        WorldCity("colombo", "Colombo", "Sri Lanka", 6.9271, 79.8612, "Asia/Colombo"),
        WorldCity("kabul", "Kabul", "Afghanistan", 34.5553, 69.2075, "Asia/Kabul"),

        // Southeast & East Asia
        WorldCity("kuala_lumpur", "Kuala Lumpur", "Malaysia", 3.1390, 101.6869, "Asia/Kuala_Lumpur"),
        WorldCity("singapore", "Singapore", "Singapore", 1.3521, 103.8198, "Asia/Singapore"),
        WorldCity("jakarta", "Jakarta", "Indonesia", -6.2088, 106.8456, "Asia/Jakarta"),
        WorldCity("surabaya", "Surabaya", "Indonesia", -7.2575, 112.7521, "Asia/Jakarta"),
        WorldCity("bandung", "Bandung", "Indonesia", -6.9175, 107.6191, "Asia/Jakarta"),
        WorldCity("medan", "Medan", "Indonesia", 3.5952, 98.6722, "Asia/Jakarta"),
        WorldCity("makassar", "Makassar", "Indonesia", -5.1477, 119.4327, "Asia/Makassar"),
        WorldCity("bangkok", "Bangkok", "Thailand", 13.7563, 100.5018, "Asia/Bangkok"),
        WorldCity("manila", "Manila", "Philippines", 14.5995, 120.9842, "Asia/Manila"),
        WorldCity("tokyo", "Tokyo", "Japan", 35.6762, 139.6503, "Asia/Tokyo"),
        WorldCity("osaka", "Osaka", "Japan", 34.6937, 135.5023, "Asia/Tokyo"),
        WorldCity("seoul", "Seoul", "South Korea", 37.5665, 126.9780, "Asia/Seoul"),
        WorldCity("beijing", "Beijing", "China", 39.9042, 116.4074, "Asia/Shanghai"),
        WorldCity("shanghai", "Shanghai", "China", 31.2304, 121.4737, "Asia/Shanghai"),
        WorldCity("hong_kong", "Hong Kong", "China", 22.3193, 114.1694, "Asia/Hong_Kong"),

        // Europe
        WorldCity("london", "London", "United Kingdom", 51.5074, -0.1278, "Europe/London"),
        WorldCity("birmingham", "Birmingham", "United Kingdom", 52.4862, -1.8904, "Europe/London"),
        WorldCity("manchester", "Manchester", "United Kingdom", 53.4808, -2.2426, "Europe/London"),
        WorldCity("edinburgh", "Edinburgh", "United Kingdom", 55.9533, -3.1883, "Europe/London"),
        WorldCity("dublin", "Dublin", "Ireland", 53.3498, -6.2603, "Europe/Dublin"),
        WorldCity("paris", "Paris", "France", 48.8566, 2.3522, "Europe/Paris"),
        WorldCity("marseille", "Marseille", "France", 43.2965, 5.3698, "Europe/Paris"),
        WorldCity("lyon", "Lyon", "France", 45.7640, 4.8357, "Europe/Paris"),
        WorldCity("brussels", "Brussels", "Belgium", 50.8503, 4.3517, "Europe/Brussels"),
        WorldCity("amsterdam", "Amsterdam", "Netherlands", 52.3676, 4.9041, "Europe/Amsterdam"),
        WorldCity("rotterdam", "Rotterdam", "Netherlands", 51.9244, 4.4777, "Europe/Amsterdam"),
        WorldCity("berlin", "Berlin", "Germany", 52.5200, 13.4050, "Europe/Berlin"),
        WorldCity("munich", "Munich", "Germany", 48.1351, 11.5820, "Europe/Berlin"),
        WorldCity("frankfurt", "Frankfurt", "Germany", 50.1109, 8.6821, "Europe/Berlin"),
        WorldCity("hamburg", "Hamburg", "Germany", 53.5511, 9.9937, "Europe/Berlin"),
        WorldCity("zurich", "Zurich", "Switzerland", 47.3769, 8.5417, "Europe/Zurich"),
        WorldCity("vienna", "Vienna", "Austria", 48.2082, 16.3738, "Europe/Vienna"),
        WorldCity("madrid", "Madrid", "Spain", 40.4168, -3.7038, "Europe/Madrid"),
        WorldCity("barcelona", "Barcelona", "Spain", 41.3874, 2.1686, "Europe/Madrid"),
        WorldCity("rome", "Rome", "Italy", 41.9028, 12.4964, "Europe/Rome"),
        WorldCity("milan", "Milan", "Italy", 45.4642, 9.1900, "Europe/Rome"),
        WorldCity("stockholm", "Stockholm", "Sweden", 59.3293, 18.0686, "Europe/Stockholm"),
        WorldCity("oslo", "Oslo", "Norway", 59.9139, 10.7522, "Europe/Oslo"),
        WorldCity("copenhagen", "Copenhagen", "Denmark", 55.6761, 12.5683, "Europe/Copenhagen"),
        WorldCity("helsinki", "Helsinki", "Finland", 60.1699, 24.9384, "Europe/Helsinki"),
        WorldCity("warsaw", "Warsaw", "Poland", 52.2297, 21.0122, "Europe/Warsaw"),
        WorldCity("krakow", "Kraków", "Poland", 50.0647, 19.9450, "Europe/Warsaw"),
        WorldCity("athens", "Athens", "Greece", 37.9838, 23.7275, "Europe/Athens"),
        WorldCity("sarajevo", "Sarajevo", "Bosnia & Herzegovina", 43.8563, 18.4131, "Europe/Sarajevo"),
        WorldCity("moscow", "Moscow", "Russia", 55.7558, 37.6173, "Europe/Moscow"),
        WorldCity("reykjavik", "Reykjavik", "Iceland", 64.1466, -21.9426, "Atlantic/Reykjavik"),

        // North America
        WorldCity("new_york", "New York", "USA", 40.7128, -74.0060, "America/New_York"),
        WorldCity("washington_dc", "Washington, D.C.", "USA", 38.9072, -77.0369, "America/New_York"),
        WorldCity("boston", "Boston", "USA", 42.3601, -71.0589, "America/New_York"),
        WorldCity("philadelphia", "Philadelphia", "USA", 39.9526, -75.1652, "America/New_York"),
        WorldCity("chicago", "Chicago", "USA", 41.8781, -87.6298, "America/Chicago"),
        WorldCity("detroit", "Detroit", "USA", 42.3314, -83.0458, "America/Detroit"),
        WorldCity("dearborn", "Dearborn", "USA", 42.3223, -83.1763, "America/Detroit"),
        WorldCity("houston", "Houston", "USA", 29.7604, -95.3698, "America/Chicago"),
        WorldCity("dallas", "Dallas", "USA", 32.7767, -96.7970, "America/Chicago"),
        WorldCity("atlanta", "Atlanta", "USA", 33.7490, -84.3880, "America/New_York"),
        WorldCity("miami", "Miami", "USA", 25.7617, -80.1918, "America/New_York"),
        WorldCity("minneapolis", "Minneapolis", "USA", 44.9778, -93.2650, "America/Chicago"),
        WorldCity("denver", "Denver", "USA", 39.7392, -104.9903, "America/Denver"),
        WorldCity("phoenix", "Phoenix", "USA", 33.4484, -112.0740, "America/Phoenix"),
        WorldCity("los_angeles", "Los Angeles", "USA", 34.0522, -118.2437, "America/Los_Angeles"),
        WorldCity("san_francisco", "San Francisco", "USA", 37.7749, -122.4194, "America/Los_Angeles"),
        WorldCity("san_jose", "San Jose", "USA", 37.3382, -121.8863, "America/Los_Angeles"),
        WorldCity("seattle", "Seattle", "USA", 47.6062, -122.3321, "America/Los_Angeles"),
        WorldCity("honolulu", "Honolulu", "USA", 21.3069, -157.8583, "Pacific/Honolulu"),
        WorldCity("toronto", "Toronto", "Canada", 43.6532, -79.3832, "America/Toronto"),
        WorldCity("montreal", "Montreal", "Canada", 45.5017, -73.5673, "America/Toronto"),
        WorldCity("ottawa", "Ottawa", "Canada", 45.4215, -75.6972, "America/Toronto"),
        WorldCity("vancouver", "Vancouver", "Canada", 49.2827, -123.1207, "America/Vancouver"),
        WorldCity("calgary", "Calgary", "Canada", 51.0447, -114.0719, "America/Edmonton"),
        WorldCity("edmonton", "Edmonton", "Canada", 53.5461, -113.4938, "America/Edmonton"),
        WorldCity("mexico_city", "Mexico City", "Mexico", 19.4326, -99.1332, "America/Mexico_City"),

        // South America
        WorldCity("sao_paulo", "São Paulo", "Brazil", -23.5505, -46.6333, "America/Sao_Paulo"),
        WorldCity("buenos_aires", "Buenos Aires", "Argentina", -34.6037, -58.3816, "America/Argentina/Buenos_Aires"),
        WorldCity("bogota", "Bogotá", "Colombia", 4.7110, -74.0721, "America/Bogota"),
        WorldCity("santiago", "Santiago", "Chile", -33.4489, -70.6693, "America/Santiago"),
        WorldCity("lima", "Lima", "Peru", -12.0464, -77.0428, "America/Lima"),

        // Oceania
        WorldCity("sydney", "Sydney", "Australia", -33.8688, 151.2093, "Australia/Sydney"),
        WorldCity("melbourne", "Melbourne", "Australia", -37.8136, 144.9631, "Australia/Melbourne"),
        WorldCity("brisbane", "Brisbane", "Australia", -27.4698, 153.0251, "Australia/Brisbane"),
        WorldCity("perth", "Perth", "Australia", -31.9505, 115.8605, "Australia/Perth"),
        WorldCity("adelaide", "Adelaide", "Australia", -34.9285, 138.6007, "Australia/Adelaide"),
        WorldCity("auckland", "Auckland", "New Zealand", -36.8509, 174.7645, "Pacific/Auckland"),
        WorldCity("wellington", "Wellington", "New Zealand", -41.2865, 174.7762, "Pacific/Auckland")
    )

    fun filter(query: String): List<WorldCity> {
        val q = query.trim().lowercase(Locale.US)
        if (q.isEmpty()) return ALL
        return ALL.filter { city ->
            city.name.lowercase(Locale.US).contains(q) ||
                city.country.lowercase(Locale.US).contains(q) ||
                city.timezone.lowercase(Locale.US).contains(q)
        }
    }

    fun findMatching(latitude: Double, longitude: Double, timezone: String): WorldCity? {
        return ALL.firstOrNull { city ->
            abs(city.latitude - latitude) < 0.06 &&
                abs(city.longitude - longitude) < 0.06 &&
                city.timezone.equals(timezone, ignoreCase = true)
        } ?: ALL.firstOrNull { city ->
            abs(city.latitude - latitude) < 0.02 && abs(city.longitude - longitude) < 0.02
        }
    }

    fun suggestForTimezone(zoneId: String = ZoneId.systemDefault().id): WorldCity =
        ALL.firstOrNull { it.timezone.equals(zoneId, ignoreCase = true) } ?: DEFAULT

    fun availableTimezones(): List<String> {
        val deviceZone = ZoneId.systemDefault().id
        return buildList {
            add(deviceZone)
            addAll(
                ZoneId.getAvailableZoneIds()
                    .filter {
                        it.contains("/") &&
                            !it.startsWith("Etc/") &&
                            !it.startsWith("SystemV/") &&
                            it != deviceZone
                    }
                    .sorted()
            )
        }
    }
}
