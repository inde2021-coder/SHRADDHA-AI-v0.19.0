package `in`.shraddha.ai.operator.website

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AkkpsFieldAliasCatalogTest {
    @Test fun farmerIdentityAndDistrictLabelsMapToCanonicalAkKpsFields() {
        assertEquals("farmerName", AkkpsFieldAliasCatalog.canonicalKey("Farmer Name"))
        assertEquals("farmerName", AkkpsFieldAliasCatalog.canonicalKey("नाम"))
        assertEquals("farmerId", AkkpsFieldAliasCatalog.canonicalKey("Farmer ID"))
        assertEquals("farmerId", AkkpsFieldAliasCatalog.canonicalKey("पंजीयन क्रमांक"))
        assertEquals("district", AkkpsFieldAliasCatalog.canonicalKey("District"))
        assertEquals("district", AkkpsFieldAliasCatalog.canonicalKey("जिला"))
    }

    @Test fun suppliedFarmerPlotAndAwdScreenshotsHaveCanonicalFieldAliases() {
        val expected = mapOf(
            "Crop Establishment Method" to "cropEstablishmentMethod",
            "Planting Date" to "plantingDate",
            "Village / Block Number" to "villageBlockNumber",
            "Is the baseline practice continuous flooding?" to "isTheBaselinePracticeContinuousFlooding",
            "Paddy Area Covered (acres)" to "paddyAreaCoveredAcres",
            "Actual Yield (qtl/acre)" to "actualYieldQtlAcre",
            "Pumping Hours / Season" to "pumpingHoursSeason",
            "Total Land Area (acres)" to "totalLandAreaAcres",
            "Soil Organic Carbon (%)" to "soilOrganicCarbon",
            "Urea (NPK)" to "ureaNpk",
            "Fertilizer Application Dates" to "fertilizerApplicationDates",
            "Sensor / IoT Reference" to "sensorIoTReference",
            "Field Visits / Audit Logs" to "fieldVisitsAuditLogs",
            "Cultivation Cost (INR)" to "cultivationCostInr",
            "Water Saved (%)" to "waterSaved",
            "Male Laborers" to "maleLaborers",
            "Female Laborers" to "femaleLaborers",
            "Other Gender Laborers" to "otherGenderLaborers",
            "Total Laborers" to "totalLaborers",
            "Organic Quantity (tons/acre)" to "organicQuantityTonsAcre",
            "Straw Quantity (tons/acre)" to "strawQuantityTonsAcre",
            "Does the plot have an Inlet and outlet / micro irrigation system?" to "doesThePlotHaveAnInletAndOutletMicroIrrigationSystem",
            "Does the farmer want to change from continuous flooding to intermittent flooding?" to "doesTheFarmerWantToChangeFromContinuousFloodingToIntermittentFlooding",
            "Does the farmer have complete control over the water level in the field?" to "doesTheFarmerHaveCompleteControlOverTheWaterLevelInTheField",
            "Pre-season Water Condition" to "preSeasonWaterCondition",
            "Baseline Emission Factor Source" to "baselineEmissionFactorSource",
            "Typical Water Depth (cm)" to "typicalWaterDepthCm",
            "Yield (qtl/acre)" to "yieldQtlAcre",
            "Irrigation decision maker's gender" to "irrigationDecisionMakerSGender",
            "Crop Duration (days)" to "cropDurationDays",
            "Drying Event Dates" to "dryingEventDates",
            "Re-flooding Dates" to "refloodingDates",
            "Field Water Tube Used" to "fieldWaterTubeUsed",
            "Organic Amendment Type" to "organicAmendmentType",
            "Who decides when to irrigate?" to "irrigationDecisionMaker",
            "Farmer Adoption Confirmed" to "farmerAdoptionConfirmed",
            "Signer (farmer)" to "signerFarmer",
            "Signed date" to "signedDate",
            "Witness" to "witness",
            "Land Deed Page 1" to "landDeedPage1",
            "Father's Name" to "fatherName",
            "Mother's Name" to "motherName",
            "Phone Number" to "phoneNumber",
            "Farmer Gender" to "farmerGender",
            "Identity Type" to "identityType",
            "Aadhaar Number" to "aadhaarNumber",
            "Aadhaar Front" to "aadhaarFront",
            "Aadhaar Back" to "aadhaarBack",
            "Address" to "address",
            "Add Plot" to "plotLink",
            "Search and select a plot" to "plotLink",
            "Add Farmer" to "linkedFarmers",
            "Search and select a farmer" to "linkedFarmers",
            "किसान जोड़ें" to "linkedFarmers",
            "Witness (optional)" to "witness",
            "Harvest Date" to "harvestDate",
            "First Irrigation Date" to "firstIrrigationDate",
            "Max Dry-down (cm below surface)" to "maxDryDownCm",
            "Field Water Tube Used" to "fieldWaterTubeUsed",
            "Water Level at Each Visit" to "waterLevelAtEachVisit",
            "Soil Type" to "soilType",
            "Soil pH" to "soilPh",
            "Drainage" to "drainage",
            "Field is leveled" to "fieldIsLeveled",
            "Organic Application Date" to "organicApplicationDate",
            "Straw Management" to "strawManagement",
            "Straw Incorporation Date" to "strawIncorporationDate",
            "Organic / Straw Notes" to "organicStrawNotes",
            "Other Fertilizers Name" to "otherFertilizerName",
            "Quantity (kg/acre)" to "otherFertilizerQuantity",
            "Applications" to "otherFertilizerApplications",
            "Irrigation Source" to "irrigationSource",
            "Pump Type" to "pumpType",
            "Electricity (kWh)" to "electricityKwh",
            "Field Photos" to "fieldPhotos",
            "Verifier Notes" to "verifierNotes",
            "Visit Date" to "visitDate",
            "Visitor" to "visitorName"
        )
        expected.forEach { (label, canonical) ->
            assertEquals(label, canonical, AkkpsFieldAliasCatalog.canonicalKey(label))
        }
    }

    @Test fun canonicalFieldIncludesHindiAndEnglishMatchingAliases() {
        val labels = AkkpsFieldAliasCatalog.labelsForCanonical("surveyNumber")
        assertTrue(labels.contains("surveyNumber"))
        assertTrue(labels.contains("खसरा नंबर"))
        assertTrue(labels.contains("सर्वे नंबर"))
    }

    @Test fun distinguishesVillageFromVillageBlockNumberAliases() {
        assertEquals("village", AkkpsFieldAliasCatalog.canonicalKey("Village"))
        assertEquals("village", AkkpsFieldAliasCatalog.canonicalKey("गाँव"))
        assertEquals("village", AkkpsFieldAliasCatalog.canonicalKey("गांव"))
        assertEquals("villageBlockNumber", AkkpsFieldAliasCatalog.canonicalKey("Village / Block Number"))
        assertEquals("villageBlockNumber", AkkpsFieldAliasCatalog.canonicalKey("गाँव ब्लॉक नंबर"))
    }

    @Test fun normalisedLabelsAreRecognisedWithoutChangingUnknownFields() {
        assertTrue(AkkpsFieldAliasCatalog.isKnownAlias("  FARMER   CODE "))
        assertEquals("Custom Field", AkkpsFieldAliasCatalog.canonicalKey("Custom Field"))
        assertEquals("yieldQtlAcre", AkkpsFieldAliasCatalog.canonicalKey("Yield (qtl/acre)"))
        assertEquals("Yield (kg/acre)", AkkpsFieldAliasCatalog.canonicalKey("Yield (kg/acre)"))
    }

    @Test fun remainingDocumentedScreenshotLabelsStayMapped() {
        val expected = mapOf(
            "Stratum Water Regime" to "stratumWaterRegime",
            "Sowing Date" to "sowingDate",
            "Flowering Date" to "floweringDate",
            "AWD Cycles" to "awdCycles",
            "Max Dry-down" to "maxDryDownCm",
            "Crop Loss Notes" to "cropLossNotes",
            "Kharif Season Water Source" to "kharifWaterSource",
            "Historical Yields" to "historicalYields",
            "Water Source Shared with Other Farmers" to "waterSourceShared",
            "Farmer Adoption Confirmed" to "farmerAdoptionConfirmed",
            "Water Saved (%)" to "waterSaved",
            "Cultivation Cost (INR)" to "cultivationCostInr",
            "Irrigations / Season" to "irrigationsSeason",
            "Organic / Straw Notes" to "organicStrawNotes",
            "Organic Quantity (tons/acre)" to "organicQuantityTonsAcre",
            "Straw Quantity (tons/acre)" to "strawQuantityTonsAcre",
            "Straw Incorporation Date" to "strawIncorporationDate",
            "Other Fertilizers Name" to "otherFertilizerName",
            "Other Fertilizers Quantity (kg/acre)" to "otherFertilizerQuantity",
            "Other Fertilizers Applications" to "otherFertilizerApplications",
            "Irrigation Decision Maker" to "irrigationDecisionMaker",
            "Irrigation Decision Maker's Gender" to "irrigationDecisionMakerSGender",
            "Does the plot have an Inlet and outlet / micro irrigation system?" to "doesThePlotHaveAnInletAndOutletMicroIrrigationSystem",
            "Does the farmer want to change from continuous flooding to intermittent flooding?" to "doesTheFarmerWantToChangeFromContinuousFloodingToIntermittentFlooding",
            "Does the farmer have complete control over the water level in the field?" to "doesTheFarmerHaveCompleteControlOverTheWaterLevelInTheField"
        )
        expected.forEach { (label, canonical) ->
            assertEquals(label, canonical, AkkpsFieldAliasCatalog.canonicalKey(label))
        }
    }

}

}
