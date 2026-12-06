package com.Lia.assistant.voice

import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class LiaToolCatalogTest {
    @Test
    fun exposesDirectAkkpsRunnerAndPairedPcBrowserTools() {
        val declarations = LiaToolCatalog.declarations()
        val names = (0 until declarations.length()).mapNotNull { declarations.optJSONObject(it)?.optString("name") }
        assertTrue(names.contains("open_akkps_runner"))
        assertTrue(names.contains("inspect_akkps_runner"))
        assertTrue(names.contains("get_akkps_runner_inventory"))
        val runnerTool = (0 until declarations.length()).mapNotNull { declarations.optJSONObject(it) }
            .first { it.optString("name") == "open_akkps_runner" }
        assertTrue(runnerTool.optJSONObject("parameters")?.optJSONObject("properties")?.has("command") == true)
        assertTrue(runnerTool.optString("description").contains("map Draw/Edit"))
        assertTrue(names.contains("control_paired_pc"))
        assertTrue(names.contains("start_app_workflow_training"))
        val phoneTool = (0 until declarations.length()).mapNotNull { declarations.optJSONObject(it) }
            .first { it.optString("name") == "control_phone" }
        assertTrue(phoneTool.optString("description").contains("mobile_data"))
        assertTrue(phoneTool.optString("description").contains("airplane"))
        val trainingTool = (0 until declarations.length()).mapNotNull { declarations.optJSONObject(it) }
            .first { it.optString("name") == "start_app_workflow_training" }
        assertTrue(trainingTool.optJSONObject("parameters")?.optJSONObject("properties")?.has("app_name") == true)
        assertTrue(trainingTool.optString("description").contains("does not record or execute actions in the background"))
        val pcTool = (0 until declarations.length()).mapNotNull { declarations.optJSONObject(it) }
            .first { it.optString("name") == "control_paired_pc" }
        val description = pcTool.optString("description")
        val pcParams = pcTool.optJSONObject("parameters")?.optJSONObject("properties")
        assertTrue(pcParams?.has("operation") == true)
        assertTrue(pcParams?.has("values") == true)
        assertTrue(pcParams?.has("record_id") == true)
        assertTrue(description.contains("akkps_open"))
        assertTrue(description.contains("akkps_runner"))
        assertTrue(description.contains("ocr_click"))
        assertTrue(description.contains("click_text"))
        assertTrue(description.contains("key_press"))
        assertTrue(description.contains("file_manage"))
        assertTrue(description.contains("system_control"))
        assertTrue(pcParams?.has("label") == true)
        assertTrue(pcParams?.has("path") == true)
        assertTrue(pcParams?.has("destination") == true)
        assertTrue(pcParams?.has("content") == true)
        assertTrue(pcParams?.has("command") == true)
        assertTrue(pcParams?.has("x") == true)
        assertTrue(pcParams?.has("text") == true)
        assertTrue(pcParams?.has("chord") == true)
        assertTrue(description.contains("akkps_inspect"))
        assertTrue(description.contains("akkps_module"))
        assertTrue(description.contains("akkps_workflow"))
        assertTrue(description.contains("fill_awd_row"))
        assertTrue(description.contains("autocomplete"))
        assertTrue(description.contains("upload_boundary_kml"))
        assertTrue(description.contains("reopen_plot_after_boundary_upload"))
        assertFalse("Catalog must not advertise unsupported screenshot actions", description.contains("screenshot"))
        assertFalse("Catalog must not advertise unsupported web_search actions", description.contains("web_search"))
    }
}
