package com.Lia.assistant.ui.screens.expert

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.Lia.assistant.ui.components.NovaButton
import com.Lia.assistant.ui.components.NovaButtonType
import com.Lia.assistant.ui.components.NovaGlassCard
import com.Lia.assistant.ui.components.NovaTopBar
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.nightSky
import java.text.DecimalFormat
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding

@Composable
fun EngineeringWorkbenchScreen(navController: NavController) {
    val colors = LocalNovaColors.current
    val isEnglishUi = LocalContext.current.resources.configuration.locales[0].language == "en"
    var voltage by remember { mutableStateOf("") }
    var resistance by remember { mutableStateOf("") }
    var current by remember { mutableStateOf("") }
    var ledSupply by remember { mutableStateOf("") }
    var ledForward by remember { mutableStateOf("") }
    var ledCurrent by remember { mutableStateOf("") }
    var dividerSupply by remember { mutableStateOf("") }
    var topResistor by remember { mutableStateOf("") }
    var bottomResistor by remember { mutableStateOf("") }
    var result by remember { mutableStateOf(if (isEnglishUi) "Calculation results will appear here." else "गणना के परिणाम यहाँ दिखेंगे।") }
    var projectName by remember { mutableStateOf("") }
    var seriesLedCount by remember { mutableStateOf("") }
    var netlist by remember { mutableStateOf("") }
    var circuitNetlist by remember { mutableStateOf("") }
    var boardWidthMm by remember { mutableStateOf("") }
    var boardHeightMm by remember { mutableStateOf("") }
    var plateThicknessMm by remember { mutableStateOf("") }
    var holeDiameterMm by remember { mutableStateOf("") }
    var holeOffsetMm by remember { mutableStateOf("") }
    var pendingNetlist by remember { mutableStateOf("") }
    var exportText by remember { mutableStateOf("") }
    var showExportDialog by remember { mutableStateOf(false) }
    val fmt = remember { DecimalFormat("0.####") }
    val context = LocalContext.current
    val netlistLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) runCatching {
            context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(pendingNetlist) }
                ?: error("Could not open netlist export destination.")
        }.onSuccess { result = "SPICE netlist exported. Run it with an external SPICE simulator after reviewing the generic diode model." }
            .onFailure { result = it.localizedMessage ?: "Netlist export failed." }
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) runCatching {
            context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(exportText) }
                ?: error("Could not open export destination.")
        }.onSuccess { result = "Engineering worksheet CSV exported." }
            .onFailure { result = it.localizedMessage ?: "CSV export failed." }
    }
    Column(Modifier.fillMaxSize().nightSky().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        NovaTopBar(title = if (isEnglishUi) "Engineering Workbench" else "इंजीनियरिंग कार्यक्षेत्र", navigationIcon = {
            IconButton(onClick = { navController.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = if (isEnglishUi) "Back" else "वापस", tint = colors.textPrimary) }
        })
        NovaGlassCard {
            Text("OHM'S LAW • V = I × R", color = colors.accent)
            OutlinedTextField(value = voltage, onValueChange = { voltage = it.take(20) }, placeholder = { Text(if (isEnglishUi) "Voltage (V)" else "वोल्टेज (V)") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = resistance, onValueChange = { resistance = it.take(20) }, placeholder = { Text(if (isEnglishUi) "Resistance (Ω)" else "रेज़िस्टेंस (Ω)") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = current, onValueChange = { current = it.take(20) }, placeholder = { Text(if (isEnglishUi) "Current (A)" else "करंट (A)") }, modifier = Modifier.fillMaxWidth())
            NovaButton(text = if (isEnglishUi) "Calculate V / I / R / Power" else "V / I / R / पावर की गणना करें", onClick = {
                val v=voltage.toDoubleOrNull(); val r=resistance.toDoubleOrNull(); val i=current.toDoubleOrNull()
                val calculated = EngineeringCalculations.ohmsLaw(v, r, i)
                result = if (calculated == null) {
                    if (isEnglishUi) "Enter finite, non-negative values. Resistance must be greater than zero and the calculation must remain within supported limits." else "सीमित और शून्य या धनात्मक मान दर्ज करें। रेज़िस्टेंस शून्य से अधिक होना चाहिए और गणना निर्धारित सीमा में रहनी चाहिए।"
                } else {
                    buildList {
                        calculated.currentFromVoltageAndResistance?.let { add(if (isEnglishUi) "Current from V/R = ${fmt.format(it)} A" else "V/R से करंट = ${fmt.format(it)} A") }
                        calculated.powerFromVoltageAndResistance?.let { add(if (isEnglishUi) "Power from V²/R = ${fmt.format(it)} W" else "V²/R से पावर = ${fmt.format(it)} W") }
                        if (v != null && i != null && i == 0.0) add(if (isEnglishUi) "Resistance cannot be determined from V/I at 0 A" else "0 A पर V/I से रेज़िस्टेंस निर्धारित नहीं हो सकता")
                        else calculated.resistanceFromVoltageAndCurrent?.let { add(if (isEnglishUi) "Resistance from V/I = ${fmt.format(it)} Ω" else "V/I से रेज़िस्टेंस = ${fmt.format(it)} Ω") }
                        calculated.powerFromVoltageAndCurrent?.let { add(if (isEnglishUi) "Power from V×I = ${fmt.format(it)} W" else "V×I से पावर = ${fmt.format(it)} W") }
                        calculated.voltageFromCurrentAndResistance?.let { add(if (isEnglishUi) "Voltage from I×R = ${fmt.format(it)} V" else "I×R से वोल्टेज = ${fmt.format(it)} V") }
                    }.joinToString("\n").ifBlank { if (isEnglishUi) "Enter at least two values to calculate." else "गणना के लिए कम-से-कम दो मान दर्ज करें।" }
                }
            }, modifier = Modifier.fillMaxWidth())
        }
        NovaGlassCard {
            Text(if (isEnglishUi) "LED Series Resistor" else "LED सीरीज़ रेज़िस्टर", color = colors.accent)
            OutlinedTextField(value = ledSupply, onValueChange = { ledSupply=it.take(20) }, placeholder = { Text(if (isEnglishUi) "Supply voltage (V)" else "सप्लाई वोल्टेज (V)") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = ledForward, onValueChange = { ledForward=it.take(20) }, placeholder = { Text(if (isEnglishUi) "LED forward voltage (V)" else "LED फ़ॉरवर्ड वोल्टेज (V)") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = ledCurrent, onValueChange = { ledCurrent=it.take(20) }, placeholder = { Text(if (isEnglishUi) "Target current (mA)" else "लक्षित करंट (mA)") }, modifier = Modifier.fillMaxWidth())
            NovaButton(text = if (isEnglishUi) "Calculate LED resistor" else "LED रेज़िस्टर की गणना करें", onClick = {
                val vs=ledSupply.toDoubleOrNull(); val vf=ledForward.toDoubleOrNull(); val ma=ledCurrent.toDoubleOrNull()
                val calculation = if (vs != null && vf != null && ma != null) EngineeringCalculations.ledSeriesResistor(vs, vf, ma) else null
                result = if (calculation != null) {
                    if (isEnglishUi) "Required resistance: ${fmt.format(calculation.resistanceOhms)} Ω\nMinimum resistor power: ${fmt.format(calculation.resistorPowerWatts)} W\nChoose the next higher standard resistance and a suitable power rating." else "आवश्यक रेज़िस्टेंस: ${fmt.format(calculation.resistanceOhms)} Ω\nन्यूनतम रेज़िस्टर पावर: ${fmt.format(calculation.resistorPowerWatts)} W\nअगला बड़ा मानक रेज़िस्टेंस और उचित पावर रेटिंग चुनें।"
                } else if (isEnglishUi) "Supply voltage must exceed the LED forward voltage. Current must be between 0 and 1000 mA, and all values must be finite." else "सप्लाई वोल्टेज LED के फ़ॉरवर्ड वोल्टेज से अधिक होना चाहिए। करंट 0 से 1000 mA के बीच और सभी मान सीमित होने चाहिए।"
            }, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
        }
        NovaGlassCard {
            Text(if (isEnglishUi) "Resistive Voltage Divider" else "रेज़िस्टिव वोल्टेज डिवाइडर", color = colors.accent)
            OutlinedTextField(value = dividerSupply, onValueChange = { dividerSupply=it.take(20) }, placeholder = { Text(if (isEnglishUi) "Input voltage (V)" else "इनपुट वोल्टेज (V)") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = topResistor, onValueChange = { topResistor=it.take(20) }, placeholder = { Text(if (isEnglishUi) "Upper resistor (Ω)" else "ऊपरी रेज़िस्टर (Ω)") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = bottomResistor, onValueChange = { bottomResistor=it.take(20) }, placeholder = { Text(if (isEnglishUi) "Lower resistor (Ω)" else "निचला रेज़िस्टर (Ω)") }, modifier = Modifier.fillMaxWidth())
            NovaButton(text = if (isEnglishUi) "Calculate voltage divider" else "वोल्टेज डिवाइडर की गणना करें", onClick = {
                val vin=dividerSupply.toDoubleOrNull(); val r1=topResistor.toDoubleOrNull(); val r2=bottomResistor.toDoubleOrNull()
                val calculation = if (vin != null && r1 != null && r2 != null) EngineeringCalculations.voltageDivider(vin, r1, r2) else null
                result = if (calculation != null) {
                    if (isEnglishUi) "Unloaded output: ${fmt.format(calculation.outputVolts)} V\nDivider current: ${fmt.format(calculation.currentAmps)} A\nTotal resistance: ${fmt.format(calculation.totalResistanceOhms)} Ω\nInclude load impedance in a real design; connecting a load will reduce the output." else "बिना लोड आउटपुट: ${fmt.format(calculation.outputVolts)} V\nडिवाइडर करंट: ${fmt.format(calculation.currentAmps)} A\nकुल रेज़िस्टेंस: ${fmt.format(calculation.totalResistanceOhms)} Ω\nवास्तविक डिज़ाइन में लोड इम्पीडेंस शामिल करें; लोड जुड़ने पर आउटपुट घटेगा।"
                } else if (isEnglishUi) "Enter a finite input voltage and positive resistor values; the total must remain within the supported numeric range." else "सीमित इनपुट वोल्टेज और धनात्मक रेज़िस्टर मान दर्ज करें; कुल मान संख्यात्मक सीमा में होने चाहिए।"
            }, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
        }
        NovaGlassCard {
            Text(if (isEnglishUi) "Local DC Circuit Simulator" else "लोकल DC सर्किट सिम्युलेटर", color = colors.accent)
            Text(if (isEnglishUi) "Supported: resistors (R), DC voltage sources (V), DC current sources (I), and ground node 0. This is a limited DC operating-point solver, not transient or AC SPICE." else "समर्थित: रेज़िस्टर (R), DC वोल्टेज स्रोत (V), DC करंट स्रोत (I), ग्राउंड नोड 0। यह सीमित DC ऑपरेटिंग-पॉइंट सॉल्वर है, ट्रांज़िएंट/AC SPICE नहीं।", color = colors.textSecondary)
            OutlinedTextField(value = circuitNetlist, onValueChange = { circuitNetlist = it.take(32_000) }, placeholder = { Text(if (isEnglishUi) "Enter a SPICE-compatible DC netlist" else "SPICE-संगत DC नेटलिस्ट दर्ज करें") }, modifier = Modifier.fillMaxWidth(), minLines = 6)
            NovaButton(text = if (isEnglishUi) "Run local DC simulation" else "लोकल DC सिमुलेशन चलाएँ", onClick = {
                result = CircuitDcSolver.solve(circuitNetlist).fold(
                    onSuccess = { solved ->
                        (if (isEnglishUi) "DC operating point\n" else "DC ऑपरेटिंग पॉइंट\n") + solved.nodeVoltages.entries.joinToString("\n") { (node, volts) -> "V($node) = ${fmt.format(volts)} V" } +
                            if (solved.voltageSourceCurrents.isEmpty()) "" else "\n\nVoltage source currents\n" +
                                solved.voltageSourceCurrents.entries.joinToString("\n") { (name, amps) -> "I($name) = ${fmt.format(amps)} A" }
                    },
                    onFailure = { if (isEnglishUi) "Simulation failed: ${it.message ?: "Invalid circuit"}" else "सिमुलेशन विफल: ${it.message ?: "सर्किट अमान्य है"}" }
                )
            }, modifier = Modifier.fillMaxWidth())
            NovaButton(text = if (isEnglishUi) "Export simulation netlist" else "सिमुलेशन नेटलिस्ट एक्सपोर्ट करें", onClick = {
                pendingNetlist = circuitNetlist
                netlistLauncher.launch("shraddha-dc-circuit.cir")
            }, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
        }
        NovaGlassCard {
            Text(if (isEnglishUi) "Circuit Project • SPICE Netlist" else "सर्किट प्रोजेक्ट • SPICE नेटलिस्ट", color = colors.accent)
            OutlinedTextField(value = projectName, onValueChange = { projectName = it.take(80) }, placeholder = { Text(if (isEnglishUi) "Project name" else "प्रोजेक्ट का नाम") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = seriesLedCount, onValueChange = { seriesLedCount = it.filter(Char::isDigit).take(2) }, placeholder = { Text(if (isEnglishUi) "Number of series LEDs (1–10)" else "सीरीज़ LED की संख्या (1–10)") }, modifier = Modifier.fillMaxWidth())
            NovaButton(text = if (isEnglishUi) "Generate SPICE netlist" else "SPICE नेटलिस्ट बनाएँ", onClick = {
                val vs=ledSupply.toDoubleOrNull(); val vf=ledForward.toDoubleOrNull(); val ma=ledCurrent.toDoubleOrNull(); val count=seriesLedCount.toIntOrNull()
                if (vs==null || vf==null || ma==null || count==null || count !in 1..10 || vf<0 || ma<=0 || vs<=count*vf) {
                    result = if (isEnglishUi) "Netlist was not generated: supply voltage must exceed the combined forward voltage of all LEDs, and the current/count must be valid." else "नेटलिस्ट नहीं बनी: सप्लाई वोल्टेज कुल LED फ़ॉरवर्ड वोल्टेज से अधिक होना चाहिए और करंट/संख्या सही होनी चाहिए।"
                } else {
                    val calculation = EngineeringCalculations.ledSeriesResistor(vs, vf, ma, count)
                    if (calculation == null) {
                        result = if (isEnglishUi) "Netlist was not generated: calculated values are outside the supported numeric range." else "नेटलिस्ट नहीं बनी: गणना के मान समर्थित संख्यात्मक सीमा से बाहर हैं।"
                        return@NovaButton
                    }
                    val r=calculation.resistanceOhms
                    val lines=mutableListOf("* ${projectName.replace(Regex("[^A-Za-z0-9 _-]"), "").take(60)}")
                    lines += "V1 VCC 0 DC $vs"
                    lines += "R1 VCC N1 ${fmt.format(r)}"
                    for (index in 1..count) lines += "D$index N$index ${if(index==count) "0" else "N${index+1}"} DLED"
                    lines += ".model DLED D(Is=1e-14 N=2)"
                    lines += ".op"
                    lines += ".end"
                    netlist = lines.joinToString("\n")
                    pendingNetlist = netlist
                    result = if (isEnglishUi) "Netlist generated for $count series LEDs. Calculated resistor: ${fmt.format(r)} Ω. The generic diode model is illustrative only." else "$count सीरीज़ LED के लिए नेटलिस्ट बनी। गणना किया गया रेज़िस्टर: ${fmt.format(r)} Ω। सामान्य डायोड मॉडल केवल उदाहरण है।"
                }
            }, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
            if (netlist.isNotBlank()) {
                Text(netlist, color = colors.textSecondary)
                NovaButton(text = if (isEnglishUi) "Export .CIR netlist" else ".CIR नेटलिस्ट एक्सपोर्ट करें", onClick = { netlistLauncher.launch(projectName.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifBlank { "circuit" } + ".cir") }, modifier = Modifier.fillMaxWidth())
                NovaButton(text = if (isEnglishUi) "Export circuit BOM CSV" else "सर्किट BOM CSV एक्सपोर्ट करें", onClick = {
                    val vs=ledSupply.toDoubleOrNull()
                    val vf=ledForward.toDoubleOrNull()
                    val ma=ledCurrent.toDoubleOrNull()
                    val count=seriesLedCount.toIntOrNull()
                    if (vs == null || vf == null || ma == null || count == null ||
                        count !in 1..10 || !vs.isFinite() || !vf.isFinite() || !ma.isFinite() ||
                        vf < 0.0 || ma <= 0.0 || vs <= count * vf) {
                        result = if (isEnglishUi) "Enter valid LED values and generate a valid netlist before exporting the BOM." else "BOM एक्सपोर्ट से पहले सभी LED मान सही दर्ज करके वैध नेटलिस्ट बनाएँ।"
                    } else {
                        val calculation = EngineeringCalculations.ledSeriesResistor(vs, vf, ma, count)
                        if (calculation == null) {
                            result = if (isEnglishUi) "Calculation is outside the supported numeric range; BOM export was stopped." else "गणना समर्थित संख्यात्मक सीमा से बाहर है; BOM एक्सपोर्ट रोक दिया गया।"
                            return@NovaButton
                        }
                        val ohms=calculation.resistanceOhms
                        exportText = "Reference,Component,Quantity,Value / Rating,Notes\nR1,Resistor,1,${fmt.format(ohms)} ohm,Select next higher standard value and derated power rating\nD1..D${count},LED,${count},Generic LED,Confirm forward voltage and current from actual datasheet\nV1,DC supply,1,${vs} V,Use regulated supply with suitable protection\n"
                        exportLauncher.launch(projectName.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifBlank { "circuit" } + "-bom.csv")
                    }
                }, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
            }
        }
        NovaGlassCard {
            Text(if (isEnglishUi) "Parametric CAD • PCB Export" else "पैरामेट्रिक CAD • PCB एक्सपोर्ट", color = colors.accent)
            Text(if (isEnglishUi) "Create an editable OpenSCAD mounting plate and KiCad-compatible component-placement CSV. Verify dimensions, footprints, and clearances before fabrication." else "संपादन योग्य OpenSCAD माउंटिंग प्लेट और KiCad-संगत कंपोनेंट प्लेसमेंट CSV बनाएँ। निर्माण से पहले माप, फ़ुटप्रिंट और क्लियरेंस जाँचें।", color = colors.textSecondary)
            OutlinedTextField(value = boardWidthMm, onValueChange = { boardWidthMm = it.take(12) }, placeholder = { Text(if (isEnglishUi) "Board / plate width (mm)" else "बोर्ड / प्लेट की चौड़ाई (mm)") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = boardHeightMm, onValueChange = { boardHeightMm = it.take(12) }, placeholder = { Text(if (isEnglishUi) "Board / plate height (mm)" else "बोर्ड / प्लेट की ऊँचाई (mm)") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = plateThicknessMm, onValueChange = { plateThicknessMm = it.take(12) }, placeholder = { Text(if (isEnglishUi) "Plate thickness (mm)" else "प्लेट की मोटाई (mm)") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = holeDiameterMm, onValueChange = { holeDiameterMm = it.take(12) }, placeholder = { Text(if (isEnglishUi) "Mounting hole diameter (mm)" else "माउंटिंग होल का व्यास (mm)") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = holeOffsetMm, onValueChange = { holeOffsetMm = it.take(12) }, placeholder = { Text(if (isEnglishUi) "Hole center offset (mm)" else "होल सेंटर ऑफ़सेट (mm)") }, modifier = Modifier.fillMaxWidth())
            NovaButton(text = if (isEnglishUi) "Export OpenSCAD .SCAD" else "OpenSCAD .SCAD एक्सपोर्ट करें", onClick = {
                val values = listOf(boardWidthMm, boardHeightMm, plateThicknessMm, holeDiameterMm, holeOffsetMm).map { it.toDoubleOrNull() }
                if (values.any { it == null }) {
                    result = if (isEnglishUi) "Enter valid numeric CAD dimensions." else "सही संख्यात्मक CAD माप दर्ज करें।"
                } else {
                    val generated = EngineeringExports.openScadMountingPlate(
                        values[0]!!, values[1]!!, values[2]!!, values[3]!!, values[4]!!
                    )
                    generated.onSuccess {
                        pendingNetlist = it
                        netlistLauncher.launch("shraddha-mounting-plate.scad")
                        result = if (isEnglishUi) "OpenSCAD source generated. Review tolerances before manufacturing." else "OpenSCAD source तैयार है। निर्माण से पहले टॉलरेंस जाँचें।"
                    }.onFailure { result = it.message ?: if (isEnglishUi) "CAD export failed." else "CAD एक्सपोर्ट विफल हुआ।" }
                }
            }, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
            NovaButton(text = if (isEnglishUi) "Export KiCad placement CSV" else "KiCad प्लेसमेंट CSV एक्सपोर्ट करें", onClick = {
                val width = boardWidthMm.toDoubleOrNull()
                val height = boardHeightMm.toDoubleOrNull()
                val count = seriesLedCount.toIntOrNull()
                if (width == null || height == null || count == null) {
                    result = if (isEnglishUi) "Enter valid board dimensions and the LED count." else "बोर्ड के सही माप और LED संख्या दर्ज करें।"
                } else {
                    EngineeringExports.kicadPlacementCsv(width, height, count).onSuccess {
                        exportText = it
                        exportLauncher.launch("shraddha-kicad-placement.csv")
                    }.onFailure { result = it.message ?: if (isEnglishUi) "PCB placement export failed." else "PCB प्लेसमेंट एक्सपोर्ट विफल हुआ।" }
                }
            }, modifier = Modifier.fillMaxWidth())
        }
        NovaGlassCard {
            Text(if (isEnglishUi) "Calculation Result" else "गणना का परिणाम", color = colors.accent)
            Text(result, color = colors.textPrimary)
            NovaButton(text = if (isEnglishUi) "Export worksheet CSV" else "वर्कशीट CSV एक्सपोर्ट करें", onClick = {
                exportText = "Field,Value\nOhm voltage input,$voltage\nOhm resistance input,$resistance\nOhm current input,$current\nLED supply voltage,$ledSupply\nLED forward voltage,$ledForward\nLED target current mA,$ledCurrent\nDivider supply voltage,$dividerSupply\nDivider top resistance,$topResistor\nDivider bottom resistance,$bottomResistor\nResult,\"$result\"\n"
                exportLauncher.launch("shraddha-engineering-worksheet.csv")
            }, modifier = Modifier.fillMaxWidth())
        }
        Text(if (isEnglishUi) "This workbench performs local first-level electrical calculations. It is not SPICE, PCB routing, thermal simulation, a safety review, or a certified engineering design. Check component tolerances, power derating, load effects, and applicable standards before fabrication." else "यह कार्यक्षेत्र लोकल प्रथम-स्तरीय विद्युत गणनाएँ करता है। यह SPICE, PCB रूटिंग, थर्मल सिमुलेशन, सुरक्षा समीक्षा या प्रमाणित इंजीनियरिंग डिज़ाइन नहीं है। निर्माण से पहले कंपोनेंट टॉलरेंस, पावर डिरेटिंग, लोड प्रभाव और लागू मानकों की जाँच करें।", color = colors.textSecondary)
    }
}
