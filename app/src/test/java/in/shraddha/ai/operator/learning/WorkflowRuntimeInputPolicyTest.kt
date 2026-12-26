package `in`.shraddha.ai.operator.learning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkflowRuntimeInputPolicyTest {
    @Test
    fun typeAndFileStepsRequireActualPerRunValues() {
        val type = LearnedStep(action = "TYPE", inputTemplate = "customer_name")
        val file = LearnedStep(action = "SELECT_FILE", inputTemplate = "invoice_pdf")
        assertFalse(WorkflowRuntimeInputPolicy.resolve(type, emptyMap()).valid)
        assertFalse(WorkflowRuntimeInputPolicy.resolve(file, emptyMap()).valid)
        assertEquals("Rahul", WorkflowRuntimeInputPolicy.resolve(type, mapOf("customer_name" to "Rahul")).value)
        assertEquals("invoice.pdf", WorkflowRuntimeInputPolicy.resolve(file, mapOf("invoice_pdf" to "invoice.pdf")).value)
    }

    @Test
    fun variableNamesAreNeverUsedAsLiteralFallbackValues() {
        val step = LearnedStep(action = "TYPE", inputTemplate = "customer_name")
        val result = WorkflowRuntimeInputPolicy.resolve(step, emptyMap())
        assertFalse(result.valid)
        assertEquals(null, result.value)
        assertTrue(result.error.contains("वास्तविक input"))
    }

    @Test
    fun rejectsEmptyOversizedAndControlCharacterRuntimeValues() {
        val step = LearnedStep(action = "TYPE", inputTemplate = "customer_name")
        assertFalse(WorkflowRuntimeInputPolicy.resolve(step, mapOf("customer_name" to " ")).valid)
        assertFalse(WorkflowRuntimeInputPolicy.resolve(step, mapOf("customer_name" to "x".repeat(1001))).valid)
        assertFalse(WorkflowRuntimeInputPolicy.resolve(step, mapOf("customer_name" to "Rahul\nAdmin")).valid)
    }

    @Test
    fun nonInputStepsRemainValueFree() {
        val step = LearnedStep(action = "CLICK", targetLabel = "Search")
        assertTrue(WorkflowRuntimeInputPolicy.resolve(step, emptyMap()).valid)
        assertEquals("", WorkflowRuntimeInputPolicy.resolve(step, emptyMap()).value)
    }
}
