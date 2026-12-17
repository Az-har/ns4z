package com.pulsarnav.app.data

data class BikeModelProfile(
    val id: String,
    val name: String,
    val series: String,
    val engineSpec: String,
    val tankCapacityLiters: Float,
    val reserveCapacityLiters: Float,
    val coldTireFrontPsiSolo: Int,
    val coldTireFrontPsiPillion: Int,
    val coldTireRearPsiSolo: Int,
    val coldTireRearPsiPillion: Int,
    val tireFrontSize: String,
    val tireRearSize: String,
    val engineOilSpec: String,
    val coolantSpec: String,
    val chainSlackMm: String,
    val sparkPlugSpec: String
)

data class CountryProfile(
    val code: String,
    val name: String,
    val labelTag: String, // Clean country tag e.g. [IN], [CO]
    val dialCode: String,
    val sosNumber: String,
    val ambulanceNumber: String,
    val policeNumber: String,
    val roadsideAssistance: String,
    val currencySymbol: String,
    val currencyCode: String,
    val defaultFuelPrice: Double,
    val usesRouserBrand: Boolean = false // Rouser in LatAm markets
)

object VehicleCatalog {

    val COUNTRIES = listOf(
        CountryProfile(
            code = "IN",
            name = "India",
            labelTag = "[IN]",
            dialCode = "+91",
            sosNumber = "112",
            ambulanceNumber = "108",
            policeNumber = "100",
            roadsideAssistance = "1033",
            currencySymbol = "₹",
            currencyCode = "INR",
            defaultFuelPrice = 104.5,
            usesRouserBrand = false
        ),
        CountryProfile(
            code = "CO",
            name = "Colombia",
            labelTag = "[CO]",
            dialCode = "+57",
            sosNumber = "123",
            ambulanceNumber = "132",
            policeNumber = "112",
            roadsideAssistance = "#767",
            currencySymbol = "$",
            currencyCode = "COP",
            defaultFuelPrice = 4150.0,
            usesRouserBrand = true
        ),
        CountryProfile(
            code = "MX",
            name = "Mexico",
            labelTag = "[MX]",
            dialCode = "+52",
            sosNumber = "911",
            ambulanceNumber = "065",
            policeNumber = "911",
            roadsideAssistance = "078",
            currencySymbol = "$",
            currencyCode = "MXN",
            defaultFuelPrice = 24.5,
            usesRouserBrand = true
        ),
        CountryProfile(
            code = "AR",
            name = "Argentina",
            labelTag = "[AR]",
            dialCode = "+54",
            sosNumber = "911",
            ambulanceNumber = "107",
            policeNumber = "911",
            roadsideAssistance = "0800-888-2677",
            currencySymbol = "$",
            currencyCode = "ARS",
            defaultFuelPrice = 1180.0,
            usesRouserBrand = true
        ),
        CountryProfile(
            code = "PE",
            name = "Peru",
            labelTag = "[PE]",
            dialCode = "+51",
            sosNumber = "911",
            ambulanceNumber = "106",
            policeNumber = "105",
            roadsideAssistance = "110",
            currencySymbol = "S/",
            currencyCode = "PEN",
            defaultFuelPrice = 4.8,
            usesRouserBrand = true
        ),
        CountryProfile(
            code = "BR",
            name = "Brazil",
            labelTag = "[BR]",
            dialCode = "+55",
            sosNumber = "190",
            ambulanceNumber = "192",
            policeNumber = "190",
            roadsideAssistance = "191",
            currencySymbol = "R$",
            currencyCode = "BRL",
            defaultFuelPrice = 6.2,
            usesRouserBrand = false
        ),
        CountryProfile(
            code = "PH",
            name = "Philippines",
            labelTag = "[PH]",
            dialCode = "+63",
            sosNumber = "911",
            ambulanceNumber = "143",
            policeNumber = "117",
            roadsideAssistance = "911",
            currencySymbol = "₱",
            currencyCode = "PHP",
            defaultFuelPrice = 65.5,
            usesRouserBrand = false
        ),
        CountryProfile(
            code = "TR",
            name = "Turkey",
            labelTag = "[TR]",
            dialCode = "+90",
            sosNumber = "112",
            ambulanceNumber = "112",
            policeNumber = "112",
            roadsideAssistance = "112",
            currencySymbol = "₺",
            currencyCode = "TRY",
            defaultFuelPrice = 44.0,
            usesRouserBrand = false
        ),
        CountryProfile(
            code = "EG",
            name = "Egypt",
            labelTag = "[EG]",
            dialCode = "+20",
            sosNumber = "122",
            ambulanceNumber = "123",
            policeNumber = "122",
            roadsideAssistance = "126",
            currencySymbol = "E£",
            currencyCode = "EGP",
            defaultFuelPrice = 15.0,
            usesRouserBrand = false
        ),
        CountryProfile(
            code = "ZA",
            name = "South Africa",
            labelTag = "[ZA]",
            dialCode = "+27",
            sosNumber = "112",
            ambulanceNumber = "10177",
            policeNumber = "10111",
            roadsideAssistance = "112",
            currencySymbol = "R",
            currencyCode = "ZAR",
            defaultFuelPrice = 24.2,
            usesRouserBrand = false
        ),
        CountryProfile(
            code = "NP",
            name = "Nepal",
            labelTag = "[NP]",
            dialCode = "+977",
            sosNumber = "100",
            ambulanceNumber = "102",
            policeNumber = "100",
            roadsideAssistance = "103",
            currencySymbol = "Rs",
            currencyCode = "NPR",
            defaultFuelPrice = 175.0,
            usesRouserBrand = false
        ),
        CountryProfile(
            code = "BD",
            name = "Bangladesh",
            labelTag = "[BD]",
            dialCode = "+880",
            sosNumber = "999",
            ambulanceNumber = "999",
            policeNumber = "999",
            roadsideAssistance = "999",
            currencySymbol = "৳",
            currencyCode = "BDT",
            defaultFuelPrice = 125.0,
            usesRouserBrand = false
        ),
        CountryProfile(
            code = "GB",
            name = "United Kingdom / EU",
            labelTag = "[UK/EU]",
            dialCode = "+44",
            sosNumber = "999",
            ambulanceNumber = "999",
            policeNumber = "112",
            roadsideAssistance = "112",
            currencySymbol = "£",
            currencyCode = "GBP",
            defaultFuelPrice = 1.45,
            usesRouserBrand = false
        )
    )

    val NS400Z = BikeModelProfile(
        id = "ns400z",
        name = "Pulsar NS400Z",
        series = "NS Series • 5\" Color TFT",
        engineSpec = "373.3cc DOHC 4V Liquid-Cooled (40 PS / 35 Nm)",
        tankCapacityLiters = 12.0f,
        reserveCapacityLiters = 3.0f,
        coldTireFrontPsiSolo = 29,
        coldTireFrontPsiPillion = 29,
        coldTireRearPsiSolo = 33,
        coldTireRearPsiPillion = 37,
        tireFrontSize = "110/70-17 Tubeless",
        tireRearSize = "140/70-17 Tubeless",
        engineOilSpec = "10W-50 Fully Synthetic (1700 ml)",
        coolantSpec = "High-performance Glycol Coolant (1200 ml)",
        chainSlackMm = "20 - 30 mm (Lube every 500 km)",
        sparkPlugSpec = "Bosch VR5NEU Triple Electrode"
    )

    val MODELS = listOf(NS400Z)

    @Suppress("UNUSED_PARAMETER")
    fun getModelById(id: String): BikeModelProfile = NS400Z

    fun getCountryByCode(code: String): CountryProfile {
        return COUNTRIES.find { it.code.equals(code, ignoreCase = true) } ?: COUNTRIES.first()
    }

    fun getLocalizedBikeName(model: BikeModelProfile, country: CountryProfile): String {
        return if (country.usesRouserBrand) {
            model.name.replace("Pulsar", "Rouser")
        } else {
            model.name
        }
    }
}
