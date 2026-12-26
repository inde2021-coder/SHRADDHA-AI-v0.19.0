package `in`.shraddha.ai.operator.learning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkflowVariableBinderTest {
    @Test fun bindsOnlyExplicitAssignmentsForFieldsInSelectedWorkflow() {
        val steps = listOf(
            LearnedStep(action = "TYPE", inputTemplate = "customer_name"),
            LearnedStep(action = "TYPE", inputTemplate = "customer_email"),
            LearnedStep(action = "SELECT_FILE", inputTemplate = "invoice_file")
        )
        val values = WorkflowVariableBinder.bind(
            "create customer customer_name=Rahul Sharma, customer_email=rahul@example.com",
            steps
        )
        assertEquals("Rahul Sharma", values["customer_name"])
        assertEquals("rahul@example.com", values["customer_email"])
        assertFalse(values.containsKey("invoice_file"))
    }

    @Test fun ignoresUnlabelledValuesAndVariablesNotPresentInWorkflow() {
        val steps = listOf(LearnedStep(action = "TYPE", inputTemplate = "customer_name"))
        val values = WorkflowVariableBinder.bind(
            "create customer Rahul Sharma and phone 9876543210; unrelated=ignored",
            steps
        )
        assertTrue(values.isEmpty())
    }

    @Test fun neverBindsSecretOrCredentialVariables() {
        val steps = listOf(
            LearnedStep(action = "TYPE", inputTemplate = "password"),
            LearnedStep(action = "TYPE", inputTemplate = "otp"),
            LearnedStep(action = "TYPE", inputTemplate = "api_token"),
            LearnedStep(action = "TYPE", inputTemplate = "customer_name")
        )
        val values = WorkflowVariableBinder.bind(
            "password=sample-secret otp=123456 api_token=abc customer_name=Rahul",
            steps
        )
        assertEquals(mapOf("customer_name" to "Rahul"), values)
    }

    @Test fun rejectsCredentialLikeValuesAndUnsafeKeys() {
        assertFalse(WorkflowVariableBinder.isBindableKey("recovery_phrase"))
        assertFalse(WorkflowVariableBinder.isBindableKey("api-key"))
        assertFalse(WorkflowVariableBinder.isSafeValue("Bearer abc123"))
        assertFalse(WorkflowVariableBinder.isSafeValue("OTP 123456"))
        assertTrue(WorkflowVariableBinder.isSafeValue("Rahul Sharma"))
    }

    @Test fun routerAttachesBoundValuesOnlyToSelectedTrainedWorkflow() {
        val profile = AppTrainingProfile(
            packageName = "com.example.crm",
            displayName = "Example CRM",
            workflows = mapOf(
                "Add customer" to listOf(
                    LearnedStep(action = "TYPE", inputTemplate = "customer_name", expectedText = "Customer saved")
                )
            )
        )
        val result = NaturalLanguageWorkflowRouter.route(
            "add customer customer_name=Rahul Sharma", profile
        )
        assertEquals("Add customer", result.route?.workflowName)
        assertEquals("Rahul Sharma", result.route?.values?.get("customer_name"))
    }
}
