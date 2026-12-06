package `in`.shraddha.ai.operator.learning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class NaturalLanguageWorkflowRouterTest {
    private val profile = AppTrainingProfile(
        packageName = "com.example.crm",
        displayName = "Example CRM",
        workflows = mapOf(
            "Delete customer" to listOf(LearnedStep(action = "CLICK", targetLabel = "Delete")),
            "Update customer" to listOf(LearnedStep(action = "CLICK", targetLabel = "Edit")),
            "Send invoice" to listOf(LearnedStep(action = "CLICK", targetLabel = "Send")),
            "Download report" to listOf(LearnedStep(action = "CLICK", targetLabel = "Download")),
            "Save customer" to listOf(LearnedStep(action = "CLICK", targetLabel = "Save")),
            "Upload document" to listOf(LearnedStep(action = "SELECT_FILE", inputTemplate = "document"))
        )
    )

    @Test fun hindiDeleteRequiresExplicitConfirmation() {
        val result = NaturalLanguageWorkflowRouter.route("ग्राहक हटाओ", profile)
        assertEquals(null, result.route)
        org.junit.Assert.assertTrue(result.message.contains("high-impact"))
    }

    @Test fun hindiUpdateMatchesTrainedUpdateWorkflow() {
        val result = NaturalLanguageWorkflowRouter.route("ग्राहक अपडेट करो", profile)
        assertNotNull(result.route)
        assertEquals("Update customer", result.route?.workflowName)
    }

    @Test fun hindiSendMatchesTrainedSendWorkflow() {
        val result = NaturalLanguageWorkflowRouter.route("इनवॉइस भेजो", profile)
        assertNotNull(result.route)
        assertEquals("Send invoice", result.route?.workflowName)
    }

    @Test fun hindiDownloadMatchesTrainedDownloadWorkflow() {
        val result = NaturalLanguageWorkflowRouter.route("रिपोर्ट डाउनलोड करो", profile)
        assertNotNull(result.route)
        assertEquals("Download report", result.route?.workflowName)
    }

    @Test fun hindiSaveMatchesTrainedSaveWorkflow() {
        val result = NaturalLanguageWorkflowRouter.route("ग्राहक सेव करो", profile)
        assertNotNull(result.route)
        assertEquals("Save customer", result.route?.workflowName)
    }

    @Test fun hindiUploadMatchesTrainedUploadWorkflow() {
        val result = NaturalLanguageWorkflowRouter.route("दस्तावेज अपलोड करो", profile)
        assertNotNull(result.route)
        assertEquals("Upload document", result.route?.workflowName)
    }

    @Test fun paymentAndPublishAreNotAutomaticallyRouted() {
        assertEquals(null, NaturalLanguageWorkflowRouter.route("pay invoice", profile).route)
        assertEquals(null, NaturalLanguageWorkflowRouter.route("publish report", profile).route)
    }

    @Test fun mixedActionInstructionRequiresSeparateSteps() {
        val result = NaturalLanguageWorkflowRouter.route("search customer and send invoice", profile)
        assertEquals(null, result.route)
        org.junit.Assert.assertTrue(result.message.contains("कई अलग काम"))
    }

    @Test fun commonHindiDeleteInflectionsAndHinglishPhrasesAreBlocked() {
        listOf("ग्राहक हटा दो", "ग्राहक हटा दें", "ग्राहक मिटा देना", "customer hata do", "customer mita do")
            .forEach { command ->
                val result = NaturalLanguageWorkflowRouter.route(command, profile)
                assertEquals(command, null, result.route)
                org.junit.Assert.assertTrue(command, result.message.contains("high-impact"))
            }
    }

    @Test fun paymentAndPublishHinglishPhrasesAreBlocked() {
        listOf("invoice ka payment karo", "paise bhejo", "report publish karo", "report post")
            .forEach { command ->
                val result = NaturalLanguageWorkflowRouter.route(command, profile)
                assertEquals(command, null, result.route)
                org.junit.Assert.assertTrue(command, result.message.contains("high-impact"))
            }
    }

    @Test fun fullWidthEnglishHighImpactWordsAreNormalizedBeforeRouting() {
        val result = NaturalLanguageWorkflowRouter.route("ｐａｙ invoice", profile)
        assertEquals(null, result.route)
        org.junit.Assert.assertTrue(result.message.contains("high-impact"))
    }

    @Test fun explicitFileNameAndFolderAreBoundToTheTrainedFileStep() {
        val fileProfile = AppTrainingProfile(
            packageName = "com.example.files",
            displayName = "Files",
            workflows = mapOf(
                "Upload document" to listOf(
                    LearnedStep(action = "SELECT_FILE", inputTemplate = "document_file", expectedText = "Rahul.pdf attached")
                )
            )
        )
        val result = NaturalLanguageWorkflowRouter.route("Upload Rahul.pdf from Downloads", fileProfile)
        assertNotNull(result.route)
        assertEquals("Rahul.pdf", result.route?.values?.get("document_file"))
        assertEquals("Download", result.route?.values?.get("__file_folder"))
    }

    @Test fun explicitlyNamedRuntimeVariablesAreBoundOnlyForThisRoute() {
        val profileWithVariables = AppTrainingProfile(
            packageName = "com.example.crm",
            displayName = "Example CRM",
            workflows = mapOf(
                "Create customer" to listOf(
                    LearnedStep(action = "TYPE", targetLabel = "Full Name", inputTemplate = "customer_name", expectedText = "Customer profile"),
                    LearnedStep(action = "TYPE", targetLabel = "Work email", inputTemplate = "customer_email", expectedText = "Customer profile")
                )
            )
        )
        val result = NaturalLanguageWorkflowRouter.route(
            "Create customer customer_name=Rahul customer_email=rahul@example.org",
            profileWithVariables
        )
        assertNotNull(result.route)
        assertEquals("Rahul", result.route?.values?.get("customer_name"))
        assertEquals("rahul@example.org", result.route?.values?.get("customer_email"))
    }

    @Test fun naturalNamePhraseCanBindOneUnambiguousNameVariable() {
        val profileWithName = AppTrainingProfile(
            packageName = "com.example.crm",
            displayName = "Example CRM",
            workflows = mapOf(
                "Create customer" to listOf(
                    LearnedStep(action = "TYPE", targetLabel = "Full Name", inputTemplate = "customer_name", expectedText = "Customer profile")
                )
            )
        )
        val result = NaturalLanguageWorkflowRouter.route("Create customer named Rahul", profileWithName)
        assertEquals("Rahul", result.route?.values?.get("customer_name"))
    }

    @Test fun conversationalEnglishFieldLabelsBindOnlyUniqueTrainedInputs() {
        val profileWithVariables = AppTrainingProfile(
            packageName = "com.example.crm",
            displayName = "Example CRM",
            workflows = mapOf(
                "Create customer" to listOf(
                    LearnedStep(action = "TYPE", targetLabel = "Full Name", inputTemplate = "customer_name", expectedText = "Customer profile"),
                    LearnedStep(action = "TYPE", targetLabel = "Work email", inputTemplate = "customer_email", expectedText = "Customer profile")
                )
            )
        )
        val result = NaturalLanguageWorkflowRouter.route(
            "Create customer, fill the Full Name field with Rahul and enter rahul@example.org in the Work email field",
            profileWithVariables
        )
        assertEquals("Rahul", result.route?.values?.get("customer_name"))
        assertEquals("rahul@example.org", result.route?.values?.get("customer_email"))
    }

    @Test fun conversationalHindiFieldLabelsBindWithoutGuessingOtherFields() {
        val profileWithVariables = AppTrainingProfile(
            packageName = "com.example.crm",
            displayName = "Example CRM",
            workflows = mapOf(
                "Create customer" to listOf(
                    LearnedStep(action = "TYPE", targetLabel = "पूरा नाम", inputTemplate = "customer_name", expectedText = "Customer profile"),
                    LearnedStep(action = "TYPE", targetLabel = "Work email", inputTemplate = "customer_email", expectedText = "Customer profile")
                )
            )
        )
        val result = NaturalLanguageWorkflowRouter.route(
            "Create customer, पूरा नाम में राहुल भरो",
            profileWithVariables
        )
        assertEquals("राहुल", result.route?.values?.get("customer_name"))
        assertEquals(null, result.route?.values?.get("customer_email"))
    }

    @Test fun duplicateTrainedFieldLabelsAreNotBoundByConversationalText() {
        val ambiguous = AppTrainingProfile(
            packageName = "com.example.crm",
            displayName = "Example CRM",
            workflows = mapOf(
                "Create customer" to listOf(
                    LearnedStep(action = "TYPE", targetLabel = "Name", inputTemplate = "customer_name", expectedText = "Customer profile"),
                    LearnedStep(action = "TYPE", targetLabel = "Name", inputTemplate = "manager_name", expectedText = "Customer profile")
                )
            )
        )
        val result = NaturalLanguageWorkflowRouter.route(
            "Create customer, fill the Name field with Rahul",
            ambiguous
        )
        assertEquals(null, result.route?.values?.get("customer_name"))
        assertEquals(null, result.route?.values?.get("manager_name"))
    }

    @Test fun secretLikeRuntimeValuesAreNeverBound() {
        val profileWithVariables = AppTrainingProfile(
            packageName = "com.example.crm",
            displayName = "Example CRM",
            workflows = mapOf(
                "Create customer" to listOf(
                    LearnedStep(action = "TYPE", targetLabel = "Full Name", inputTemplate = "customer_name", expectedText = "Customer profile")
                )
            )
        )
        val result = NaturalLanguageWorkflowRouter.route("Create customer customer_name=OTP 123456", profileWithVariables)
        assertNotNull(result.route)
        assertEquals(null, result.route?.values?.get("customer_name"))
    }

    @Test fun oneFileNameIsNotReusedAcrossMultipleUploadVariables() {
        val profileWithTwoUploads = AppTrainingProfile(
            packageName = "com.example.crm",
            displayName = "Example CRM",
            workflows = mapOf(
                "Upload documents" to listOf(
                    LearnedStep(action = "SELECT_FILE", inputTemplate = "identity_file", expectedText = "Identity attached"),
                    LearnedStep(action = "SELECT_FILE", inputTemplate = "address_file", expectedText = "Address attached")
                )
            )
        )
        val result = NaturalLanguageWorkflowRouter.route("Upload Rahul.pdf", profileWithTwoUploads)
        assertNotNull(result.route)
        assertEquals(null, result.route?.values?.get("identity_file"))
        assertEquals(null, result.route?.values?.get("address_file"))
    }

    @Test fun equallyMatchingLearnedWorkflowsAskForClarification() {
        val ambiguous = AppTrainingProfile(
            packageName = "com.example.crm",
            displayName = "Example CRM",
            workflows = mapOf(
                "Save customer" to listOf(LearnedStep(action = "CLICK", targetLabel = "Save")),
                "Save invoice" to listOf(LearnedStep(action = "CLICK", targetLabel = "Save"))
            )
        )
        val result = NaturalLanguageWorkflowRouter.route("save", ambiguous)
        assertEquals(null, result.route)
        org.junit.Assert.assertTrue(result.message.contains("एक से अधिक Workflow"))
    }

    @Test fun mixedHindiActionsRequireSeparateInstructions() {
        val result = NaturalLanguageWorkflowRouter.route("ग्राहक खोजो और इनवॉइस भेजो", profile)
        assertEquals(null, result.route)
        org.junit.Assert.assertTrue(result.message.contains("कई अलग काम"))
    }

}
