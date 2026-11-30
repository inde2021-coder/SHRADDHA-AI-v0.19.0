package in.shraddha.ai.core.brain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowsBrainPlanCompilerTest {
    private fun sourcePlan(): TaskPlan {
        val intent = IntentFrame(
            kind = IntentKind.FILE_OPERATION,
            language = BrainLanguage.ENGLISH,
            originalText = "Create and inspect an Office file",
            normalizedText = "create and inspect an office file",
            confidence = 1.0
        )
        return TaskPlan(
            id = "office-chain-1",
            conversationId = "conversation-1",
            userId = "local-device",
            sourceText = intent.originalText,
            intent = intent,
            steps = listOf(
                TaskStep(
                    id = "source-step",
                    capability = "windows.files.read",
                    instruction = "path=source.txt",
                    risk = RiskLevel.HIGH,
                    approval = ApprovalPolicy.ASK_BEFORE_EXECUTION,
                    expectedOutcome = "Source read",
                    idempotencyKey = "a".repeat(64)
                )
            ),
            createdAtEpochMs = 1_700_000_000_000L,
            planHash = "b".repeat(64)
        )
    }

    @Test fun wordWriteThenReadUsesSavedFileAsNextStepInput() {
        val result = WindowsBrainPlanCompiler.compile(
            "path=report.docx\nwrite content:\nQuarterly report\nRevenue increased\nthen read",
            sourcePlan()
        )
        val steps = result.plan!!.steps
        assertEquals(listOf("office.word.write", "office.word.read"), steps.map { it.capability })
        assertEquals(setOf(steps[0].id), steps[1].dependsOn)
        assertTrue(steps[0].instruction.contains("content:\nQuarterly report\nRevenue increased"))
        assertFalse(steps[0].instruction.contains("then read"))
        assertTrue(steps[1].instruction.contains("path=report.docx"))
    }

    @Test fun excelWriteThenReadChainsTheSameWorkbookSheetAndRange() {
        val result = WindowsBrainPlanCompiler.compile(
            "path=sales.xlsx\nsheet=Sales\nrange=A1:B3\nwrite values:\nMonth\tRevenue\nJan\t100\nthen read",
            sourcePlan()
        )
        val steps = result.plan!!.steps
        assertEquals(listOf("office.excel.write", "office.excel.read"), steps.map { it.capability })
        assertEquals(setOf(steps[0].id), steps[1].dependsOn)
        assertTrue(steps[0].instruction.contains("values:\nMonth\tRevenue\nJan\t100"))
        assertFalse(steps[0].instruction.contains("then read"))
        assertTrue(steps[1].instruction.contains("path=sales.xlsx"))
        assertTrue(steps[1].instruction.contains("sheet=Sales"))
        assertTrue(steps[1].instruction.contains("range=A1:B3"))
    }

    @Test fun wordCreateThenApplyHeaderFooterThenReadIsAnOrderedChain() {
        val result = WindowsBrainPlanCompiler.compile(
            "path=letter.docx\\nheader=Shraddha AI\\nfooter=Confidential\\nwrite content:\\nMeeting summary\\nthen read",
            sourcePlan()
        )
        val steps = result.plan!!.steps
        assertEquals(
            listOf("office.word.write", "office.word.header_footer", "office.word.read"),
            steps.map { it.capability }
        )
        assertEquals(setOf(steps[0].id), steps[1].dependsOn)
        assertEquals(setOf(steps[1].id), steps[2].dependsOn)
        assertTrue(steps[1].instruction.contains("header=Shraddha AI"))
        assertTrue(steps[1].instruction.contains("footer=Confidential"))
    }

    @Test fun excelWriteThenCreateChartThenReadUsesSameWorkbook() {
        val result = WindowsBrainPlanCompiler.compile(
            "path=sales.xlsx\\nsheet=Sales\\nrange=A1:B3\\nchart_type=column\\ntitle=Revenue\\nwrite chart values:\\nMonth\\tRevenue\\nJan\\t100\\nthen read",
            sourcePlan()
        )
        val steps = result.plan!!.steps
        assertEquals(
            listOf("office.excel.write", "office.excel.create_chart", "office.excel.read"),
            steps.map { it.capability }
        )
        assertEquals(setOf(steps[0].id), steps[1].dependsOn)
        assertEquals(setOf(steps[1].id), steps[2].dependsOn)
        assertTrue(steps[1].instruction.contains("path=sales.xlsx"))
        assertTrue(steps[1].instruction.contains("range=A1:B3"))
        assertTrue(steps[2].instruction.contains("path=sales.xlsx"))
    }

    @Test fun newExcelWorkbookFeedsWriteChartAndReadStepsInOrder() {
        val result = WindowsBrainPlanCompiler.compile(
            "path=annual.xlsx\\nsheet=Sales\\nrange=A1:B3\\nchart_type=line\\ntitle=Annual revenue\\ncreate workbook\\ncreate chart\\nwrite values:\\nMonth\\tRevenue\\nJan\\t100\\nFeb\\t120\\nthen read",
            sourcePlan()
        )
        val steps = result.plan!!.steps
        assertEquals(
            listOf("office.excel.create_workbook", "office.excel.write", "office.excel.create_chart", "office.excel.read"),
            steps.map { it.capability }
        )
        assertEquals(setOf(steps[0].id), steps[1].dependsOn)
        assertEquals(setOf(steps[1].id), steps[2].dependsOn)
        assertEquals(setOf(steps[2].id), steps[3].dependsOn)
        assertTrue(steps[1].instruction.contains("sheet=Sheet1"))
        assertTrue(steps[2].instruction.contains("path=annual.xlsx"))
        assertTrue(steps[3].instruction.contains("sheet=Sheet1"))
    }

    @Test fun powerpointAppendThenReadUsesUpdatedPresentation() {
        val result = WindowsBrainPlanCompiler.compile(
            "path=briefing.pptx\ntitle=Quarterly results\nslide body:\nRevenue grew 12 percent\nthen read",
            sourcePlan()
        )
        val steps = result.plan!!.steps
        assertEquals(listOf("office.powerpoint.append_slide", "office.powerpoint.read"), steps.map { it.capability })
        assertEquals(setOf(steps[0].id), steps[1].dependsOn)
        assertTrue(steps[0].instruction.contains("body:\nRevenue grew 12 percent"))
        assertFalse(steps[0].instruction.contains("then read"))
        assertTrue(steps[1].instruction.contains("path=briefing.pptx"))
    }
}
