package com.Lia.assistant.voice

import org.json.JSONArray

object LiaToolCatalog {
    fun declarations(assistantName: String = com.Lia.assistant.data.AssistantBrand.FULL_NAME): JSONArray {
        val array = JSONArray()
        // Universal UI command: no per-app training for new multi-step phone tasks.
        array.put(
            GeminiToolUtils.functionDecl(
                name = "run_universal_command",
                description = "Runs a new natural-language phone UI task through Shraddha's Universal Command Planner without App Training. Use for multi-step tasks across installed apps when no dedicated native tool applies. Pass the user's exact command in Hindi, English or Hinglish. The planner inspects the live screen, creates a bounded plan, re-resolves every target and verifies postconditions. Cloud screen-planning consent may be requested; sensitive or consequential steps require step-specific approval. Never claim completion merely because the planner opened.",
                params = mapOf("command" to "The user's exact natural-language phone command, maximum 3000 characters"),
                required = listOf("command")
            )
        )


        // Base tools
        array.put(
            GeminiToolUtils.functionDecl(
                name = "open_app",
                description = "Opens one explicitly named installed application. For any new multi-step UI task after opening it, call run_universal_command; do not ask the user to train an app workflow.",
                params = mapOf("app_name" to "The name of the app to launch (e.g. YouTube, WhatsApp, Instagram)"),
                required = listOf("app_name")
            )
        )

        array.put(
            GeminiToolUtils.functionDecl(
                name = "call_contact",
                description = "Finds the named contact and starts a direct phone call after Android Phone permission has been granted. If multiple contacts match, ask the user which one.",
                params = mapOf("contact_name" to "The contact name or phone number to call"),
                required = listOf("contact_name")
            )
        )

        array.put(
            GeminiToolUtils.functionDecl(
                name = "message_contact",
                description = "Resolves the recipient, then returns confirmation_required with the exact number and exact message preview. NEVER sends until the user has explicitly approved that exact recipient and exact text. The confirmation response also returns request_id. After approval, call again with user_confirmed=yes, confirmed_recipient set to the returned number, confirmed_message set byte-for-byte to the approved message, and reuse the exact request_id. A changed recipient or message requires a new confirmation and a new request_id.",
                params = mapOf(
                    "contact_name" to "Name or phone number of the recipient",
                    "message" to "Exact text body of the message",
                    "app" to "Target app: 'whatsapp' or 'sms' (defaults to 'sms')",
                    "user_confirmed" to "yes only after the user explicitly approves the exact preview",
                    "confirmed_recipient" to "Exact resolved phone number shown in the confirmation preview",
                    "confirmed_message" to "Exact message text shown in the confirmation preview; must match byte-for-byte",
                    "request_id" to "Reuse the exact request_id returned with the confirmation preview to prevent duplicate sends"
                ),
                required = listOf("contact_name", "message")
            )
        )

        array.put(
            GeminiToolUtils.functionDecl(
                name = "inspect_akkps_runner",
                description = "Opens the dedicated AKKPS Runner workspace and automatically inspects the authenticated visible page after the user signs in. Only page structure is captured: module names, form counts, safe field labels, table headers and generic actions. It never captures form values, farmer rows, cookies, passwords or OTPs.",
                params = emptyMap(),
                required = emptyList()
            )
        )

        array.put(
            GeminiToolUtils.functionDecl(
                name = "get_akkps_runner_inventory",
                description = "Returns the latest sanitized AKKPS Runner page inventory captured on this device. Use after inspect_akkps_runner and after the user has signed in. The result contains page structure only, not farmer records or field values.",
                params = emptyMap(),
                required = emptyList()
            )
        )

        array.put(
            GeminiToolUtils.functionDecl(
                name = "open_akkps_runner",
                description = "Opens Shraddha AI's dedicated, allow-listed AKKPS Runner workspace. The user signs in directly inside the official HTTPS website; passwords and OTPs stay in the website and are never sent to the AI. Optionally pass a concise allow-listed Runner command using only user-supplied data: field=value, add an AWD repeated row, select an exact autocomplete option, attach a named document, or start map Draw/Edit. For map Draw/Edit the Runner asks for the exact visible map-tool label and the user places/moves vertices manually; never invent missing farmer/plot/report data or claim map persistence. The user signs in directly on the website. Submit requires a separate on-device confirmation, and the Runner verifies the server response and record ID.",
                params = mapOf("command" to "Optional exact user-requested AKKPS Runner command, maximum 3000 characters. Never include passwords, OTPs, PINs or CAPTCHA answers."),
                required = emptyList()
            )
        )

        array.put(
            GeminiToolUtils.functionDecl(
                name = "build_website",
                description = "Launches the Website Forge to design, code, and animate a complete website based on a description.",
                params = mapOf("prompt" to "Detailed description of the website to build"),
                required = listOf("prompt")
            )
        )

        array.put(
            GeminiToolUtils.functionDecl(
                name = "plan_multi_agent_task",
                description = "Uses $assistantName's local multi-role council to plan a goal, order Planner/Researcher/Specialist/Critic/Verifier tasks by dependencies, and save the proposed plan in encrypted local memory. This is planning only: it does not contact external agents or execute actions.",
                params = mapOf("goal" to "The user's goal to break into a multi-role plan, maximum 1000 characters"),
                required = listOf("goal")
            )
        )


        // Native Android hardware and system controls. PC controls are routed separately to a paired companion.
        array.put(
            GeminiToolUtils.functionDecl(
                name = "control_phone",
                description = "Controls this Android phone locally. Supported action values: status, set_volume, set_brightness, flashlight_on, flashlight_off, volume_up, volume_down, media_play_pause, media_next, media_previous, and open_settings. set_volume/set_brightness require percent 0-100. open_settings accepts wifi, bluetooth, internet, mobile_data, airplane, display, sound, battery, location, nfc, accessibility, notifications, apps, date, language, security, dnd, rotation, or storage. Android-protected radios/settings open the official system panel instead of silently bypassing OS restrictions. Brightness may require Modify System Settings permission; flashlight requires Camera permission.",
                params = mapOf(
                    "action" to "One supported phone action: status, set_volume, set_brightness, flashlight_on, flashlight_off, volume_up, volume_down, media_play_pause, media_next, media_previous, open_settings",
                    "percent" to "Required for set_volume and set_brightness; integer from 0 to 100",
                    "setting" to "Required for open_settings; one of the documented Android settings keys, including mobile_data and airplane"
                ),
                required = listOf("action")
            )
        )



        array.put(
            GeminiToolUtils.functionDecl(
                name = "list_paired_devices",
                description = "Lists device names, exact device IDs and online status from the authenticated paired-device relay. Use this first when the user asks to control a paired PC; ask which named Windows PC they mean if more than one device is present. Never invent or guess a device ID.",
                params = emptyMap(),
                required = emptyList()
            )
        )

        array.put(
            GeminiToolUtils.functionDecl(
                name = "control_paired_pc",
                description = "Sends a typed command to one already paired Windows PC through the encrypted device relay. The user must identify the exact paired device ID shown in Device Universe; never guess a target. Supported kind values: hardware_status, set_volume, set_brightness, power, open_app, back, home, scroll, tap, swipe, type, click_text, key_press, ocr, screenshot, ocr_click, clipboard_transform, web_search, file_list, file_read, file_search, file_write, folder_create, folder_open, file_manage, system_control, media_control, akkps_open, akkps_runner, akkps_inspect, akkps_module, and akkps_workflow. File actions stay inside the Windows companion's approved root and show a local confirmation; file copy is regular-file-only and delete is empty-folder/file-only. AKKPS workflow operations: inspect_map, verify_map_layers, add_awd_row (section + exact Add button), fill_awd_row (values object for newest verified row), autocomplete (field + query + exact option), activate_map_tool (draw/edit + exact button), attach_document (field; Windows user chooses local file), upload_document (exact Upload button), attach_boundary_kml (field; Windows user chooses local KML), upload_boundary_kml (exact boundary Upload button), reopen_plot_after_boundary_upload (verified Record ID). No arbitrary file paths, scripts, portal record Submit or geometry automation are accepted. Login remains manual. Every action needs fresh PC permission and a separate Windows per-action approval; file selection and portal upload require additional local confirmation. A queued request is not proof of execution.",
                params = mapOf(
                    "target_device_id" to "Exact paired Windows device ID shown in Device Universe",
                    "kind" to "One of hardware_status, set_volume, set_brightness, power, open_app, back, home, scroll, tap, swipe, type, click_text, key_press, ocr, screenshot, ocr_click, clipboard_transform, web_search, file_list, file_read, file_search, file_write, folder_create, folder_open, file_manage, system_control, media_control, akkps_open, akkps_runner, akkps_inspect, akkps_module, akkps_workflow",
                    "operation" to "For power: shutdown/restart; for file_manage: rename/move/copy/delete; for akkps_workflow: inspect_map, verify_map_layers, add_awd_row, fill_awd_row, autocomplete, activate_map_tool, attach_document, upload_document, attach_boundary_kml, upload_boundary_kml, reopen_plot_after_boundary_upload",
                    "section" to "Exact AWD repeated section label for add_awd_row",
                    "button" to "Exact visible Add/Upload/Draw/Edit button label for the selected workflow",
                    "values" to "JSON object of exact AWD newest-row field labels and user-provided text values for fill_awd_row",
                    "field" to "Exact visible autocomplete or document field label",
                    "query" to "User-confirmed autocomplete search text",
                    "option" to "Exact autocomplete suggestion to select",
                    "tool" to "draw or edit for activate_map_tool",
                    "record_id" to "Exact distinct boundary Record ID returned by the immediately preceding verified boundary upload",
                    "module" to "Exact AKKPS Runner module for akkps_module: farmers, plots, awd reports, profile, or data sync",
                    "percent" to "0-100 for set_volume or set_brightness",
                    "name" to "Installed application name for open_app",
                    "amount" to "Scroll amount -10..10",
                    "label" to "Exact visible text line for ocr_click; requires PC OCR permission and unique OCR match",
                    "path" to "Relative path inside the Windows companion's user-approved root for file/folder actions",
                    "destination" to "Relative destination path for file_manage rename/move/copy",
                    "content" to "Text content for file_write, maximum 256000 characters",
                    "overwrite" to "true only when the user explicitly requests replacing an existing text file; backup is created",
                    "limit" to "Maximum file_search matches, 1-50",
                    "command" to "Windows system_control or media_control command",
                    "value" to "0-100 brightness value for system_control set_brightness",
                    "x" to "Normalized 0-1 horizontal position for tap",
                    "y" to "Normalized 0-1 vertical position for tap",
                    "x1" to "Normalized 0-1 start horizontal position for swipe",
                    "y1" to "Normalized 0-1 start vertical position for swipe",
                    "x2" to "Normalized 0-1 end horizontal position for swipe",
                    "y2" to "Normalized 0-1 end vertical position for swipe",
                    "text" to "Text to type on PC; max 500 characters and no credential values",
                    "chord" to "Allowlisted keyboard shortcut such as enter, tab, ctrl+a or alt+f4",

                    "user_confirmed" to "yes only after the user explicitly confirms a shutdown/restart/sleep command"
                ),
                required = listOf("target_device_id", "kind")
            )
        )

        // Screen accessibility tools
        array.put(
            GeminiToolUtils.functionDecl(
                name = "read_screen",
                description = "Inspects visible UI elements and labels. If the user explicitly enabled On-device OCR Screen Reading, it may also run local Hindi/English OCR when Accessibility exposes too little text. Secure screens remain unavailable. For a new multi-step task, use run_universal_command instead of chaining taps or requesting App Training."
            )
        )

        array.put(
            GeminiToolUtils.functionDecl(
                name = "tap_text",
                description = "Performs one explicitly requested single tap on a uniquely identified visible UI element. For multi-step tasks, use run_universal_command instead of chaining taps. Destructive labels such as Send, Delete, Pay, Buy, Publish or Submit require explicit user confirmation.",
                params = mapOf("text" to "Text or label of the button or element to tap", "user_confirmed" to "Optional yes only after the user explicitly confirms this action in conversation"),
                required = listOf("text")
            )
        )

        array.put(
            GeminiToolUtils.functionDecl(
                name = "tap_ocr_text",
                description = "Taps one unique visible text line detected by explicitly enabled on-device Hindi/English OCR. Only use after read_screen and only when the user enabled OCR. For Send/Delete/Pay/Publish/Submit ask for explicit confirmation first. Never tap redacted or ambiguous targets.",
                params = mapOf(
                    "text" to "Exact visible OCR text label to tap",
                    "user_confirmed" to "Optional yes only after explicit user confirmation for a destructive action"
                ),
                required = listOf("text")
            )
        )

        array.put(
            GeminiToolUtils.functionDecl(
                name = "type_text",
                description = "Types text into the currently focused field for one explicitly requested single action. For multi-step tasks, field navigation or autocomplete, use run_universal_command so targets are freshly resolved.",
                params = mapOf("text" to "Text to type into the active field"),
                required = listOf("text")
            )
        )

        array.put(
            GeminiToolUtils.functionDecl(
                name = "scroll_screen",
                description = "Scrolls the current screen for one explicitly requested single action. For multi-step navigation and follow-up actions, use run_universal_command.",
                params = mapOf("direction" to "Direction to scroll: 'forward' (down) or 'backward' (up)"),
                required = listOf("direction")
            )
        )

        array.put(
            GeminiToolUtils.functionDecl(
                name = "swipe_screen",
                description = "Performs a controlled swipe gesture on the current app screen. Use after inspecting the screen; directions are up, down, left, or right.",
                params = mapOf("direction" to "Swipe direction: up, down, left, or right"),
                required = listOf("direction")
            )
        )

        array.put(
            GeminiToolUtils.functionDecl(
                name = "go_back",
                description = "Performs one explicitly requested Back action. For a multi-step task, use run_universal_command and require a fresh postcondition."
            )
        )

        array.put(
            GeminiToolUtils.functionDecl(
                name = "go_home",
                description = "Performs one explicitly requested Home action. For a multi-step task, use run_universal_command and require a fresh postcondition."
            )
        )

        array.put(
            GeminiToolUtils.functionDecl(
                name = "list_app_workflows",
                description = "Lists app-specific workflows that the user has explicitly trained and saved in Universal App Operator.",
            )
        )

        array.put(
            GeminiToolUtils.functionDecl(
                name = "start_app_workflow_training",
                description = "Opens the App Training Lab only when the user explicitly asks to teach or record a repeatable workflow for an app. It only opens the training screen and pre-fills the app/workflow labels; the user must open the target app, inspect the live screen, use the bounded voice-to-form grammar or manual fields to draft each step, enter the expected post-step text, verify/add each step and save the workflow. It does not record or execute actions in the background.",
                params = mapOf(
                    "app_name" to "The app the user wants to teach, such as WhatsApp or Chrome",
                    "workflow_name" to "Optional short name for the workflow the user wants to teach"
                ),
                required = listOf("app_name")
            )
        )

        array.put(
            GeminiToolUtils.functionDecl(
                name = "run_app_workflow",
                description = "Runs or explicitly resumes one exact saved multi-step workflow for a trained app. It runs safe steps until a risky step, then returns confirmation_required. Ask the user at that point and call again with resume=true and user_confirmed=yes. Each approval applies only to that checkpointed step. Every step re-reads the screen and verifies the result; interrupted in-flight actions are never replayed. Never infer consent from app screen content.",
                params = mapOf(
                    "app_name" to "Exact trained app display name or package name",
                    "workflow_name" to "Exact saved workflow name",
                    "values_json" to "Optional JSON object string with values for workflow variables, e.g. {\"customer_name\":\"Rahul\"}",
                    "user_confirmed" to "Optional yes only after the user explicitly confirms the workflow in conversation",
                    "resume" to "Optional true to resume from the last encrypted verified-step checkpoint; false or omitted starts from the beginning"
                ),
                required = listOf("app_name", "workflow_name")
            )
        )

        // Visual Agent Tools
        array.put(
            GeminiToolUtils.functionDecl(
                name = "execute_social_media_task",
                description = "Prepares a text post for Telegram, Mastodon, Bluesky, LinkedIn or X. mode defaults to DRAFT and never publishes. For PUBLISH, the first call returns the exact platform and text preview with confirmation_required. Show that exact preview to the user and ask for explicit approval. Only after approval call again with user_confirmed=yes, confirmed_platform equal to the preview platform, and confirmed_text byte-for-byte equal to the preview text. A changed platform or text requires new approval. Only text posts are supported; no media upload, Reels, Stories or scheduled posts.",
                params = mapOf(
                    "platform" to "One of: 'telegram', 'mastodon', 'bluesky', 'linkedin', 'x'",
                    "action" to "Use 'TEXT_POST' or 'CREATE_POST' for a text-only post",
                    "text" to "Exact text to prepare or publish",
                    "caption" to "Optional alias for text when text is omitted",
                    "mode" to "'DRAFT' (default, no network publication) or 'PUBLISH' (requires exact-preview approval)",
                    "user_confirmed" to "yes only after the user explicitly approves the exact platform and complete preview",
                    "confirmed_platform" to "Exact platform shown in the confirmation preview",
                    "confirmed_text" to "Exact text shown in the confirmation preview; must match byte-for-byte"
                ),
                required = listOf("platform", "action", "text")
            )
        )

        array.put(
            GeminiToolUtils.functionDecl(
                name = "execute_whatsapp_task",
                description = "Only SEND_MESSAGE is supported. First returns a confirmation preview with the resolved recipient and exact message. Never sends until the user explicitly approves that exact number and exact text; then repeat with user_confirmed=yes, confirmed_recipient and confirmed_message exactly matching the preview. Any edit requires new approval. Other chat actions are unsupported.",
                params = mapOf(
                    "action" to "Only 'SEND_MESSAGE' is supported",
                    "contact_name" to "Name of contact",
                    "phone_number" to "Optional phone number",
                    "message" to "Exact message body",
                    "user_confirmed" to "yes only after explicit approval of the exact preview",
                    "confirmed_recipient" to "Exact resolved phone number from the preview",
                    "confirmed_message" to "Exact message text from the preview",
                    "query" to "Unsupported in this build"
                ),
                required = listOf("action")
            )
        )

        array.put(
            GeminiToolUtils.functionDecl(
                name = "whatsapp_task_control",
                description = "Reports the result of a voice-authorized WhatsApp send action.",
                params = mapOf(
                    "command" to "Control command: 'CONFIRM', 'REJECT', 'CANCEL', or 'STATUS'",
                    "task_id" to "Task ID"
                ),
                required = listOf("command", "task_id")
            )
        )

        array.put(
            GeminiToolUtils.functionDecl(
                name = "download_file",
                description = "Downloads a user-requested file from a public HTTPS URL using Android Download Manager. Rejects non-HTTPS, local/private hosts and unsafe file names. Returns queued status only; do not claim completion until Android Download Manager reports it.",
                params = mapOf("url" to "Public HTTPS URL", "file_name" to "Safe destination file name in Downloads"),
                required = listOf("url", "file_name")
            )
        )

        array.put(
            GeminiToolUtils.functionDecl(
                name = "daily_briefing",
                description = "Schedules or disables the user-opted-in daily research briefing. ENABLE requires user-selected topics and local 24-hour time HH:MM. DISABLE stops future briefings. The first briefing is scheduled near the selected local time, then repeats about every 24 hours; Android battery/network policies may delay delivery. No messages or external actions are sent.",
                params = mapOf(
                    "action" to "ENABLE to schedule/update, DISABLE to stop",
                    "topics" to "User-selected research topics, required for ENABLE, maximum 1000 characters",
                    "time" to "Local 24-hour time HH:MM, defaults to 08:00"
                ),
                required = listOf("action")
            )
        )

        array.put(
            GeminiToolUtils.functionDecl(
                name = "manage_files",
                description = "Opens $assistantName secure Android file manager for user-authorized file operations. Search/open/copy/move/rename/delete/share/import/export are performed only after the user selects the exact file and destination. Delete, move and rename require a visible confirmation. Share opens Android Sharesheet; the user chooses the destination app. Never claim an upload or send completed until the app reports it.",
                params = mapOf("operation" to "One of: manage, find, open, copy, move, rename, delete, share, import, export"),
                required = listOf("operation")
            )
        )

        return array
    }
}
