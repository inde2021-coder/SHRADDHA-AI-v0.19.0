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
    var voltage by remember { mutableStateOf("") }
    var resistance by remember { mutableStateOf("") }
    var current by remember { mutableStateOf("") }
    var ledSupply by remember { mutableStateOf("") }
    var ledForward by remember { mutableStateOf("") }
    var ledCurrent by remember { mutableStateOf("") }
    var dividerSupply by remember { mutableStateOf("") }
    var topResistor by remember { mutableStateOf("") }
    var bottomResistor by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("गणना के परिणाम यहाँ दिखेंगे।") }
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
        NovaTopBar(title = "इंजीनियरिंग कार्यक्षेत्र", navigationIcon = {
            IconButton(onClick = { navController.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "वापस", tint = colors.textPrimary) }
        })
        NovaGlassCard {
            Text("OHM'S LAW • V = I × R", color = colors.accent)
            OutlinedTextField(value = voltage, onValueChange = { voltage = it.take(20) }, placeholder = { Text("वोल्टेज (V)") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = resistance, onValueChange = { resistance = it.take(20) }, placeholder = { Text("रेज़िस्टेंस (Ω)") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = current, onValueChange = { current = it.take(20) }, placeholder = { Text("करंट (A)") }, modifier = Modifier.fillMaxWidth())
            NovaButton(text = "V / I / R / पावर की गणना करें", onClick = {
                val v=voltage.toDoubleOrNull(); val r=resistance.toDoubleOrNull(); val i=current.toDoubleOrNull()
                val calculated = EngineeringCalculations.ohmsLaw(v, r, i)
                result = if (calculated == null) {
                    "सीमित और शून्य या धनात्मक मान दर्ज करें। रेज़िस्टेंस शून्य से अधिक होना चाहिए और गणना निर्धारित सीमा में रहनी चाहिए।"
                } else {
                    buildList {
                        calculated.currentFromVoltageAndResistance?.let { add("V/R से करंट = ${fmt.format(it)} A") }
                        calculated.powerFromVoltageAndResistance?.let { add("V²/R से पावर = ${fmt.format(it)} W") }
                        if (v != null && i != null && i == 0.0) add("0 A पर V/I से रेज़िस्टेंस निर्धारित नहीं हो सकता")
                        else calculated.resistanceFromVoltageAndCurrent?.let { add("V/I से रेज़िस्टेंस = ${fmt.format(it)} Ω") }
                        calculated.powerFromVoltageAndCurrent?.let { add("V×I से पावर = ${fmt.format(it)} W") }
                        calculated.voltageFromCurrentAndResistance?.let { add("I×R से वोल्टेज = ${fmt.format(it)} V") }
                    }.joinToString("\n").ifBlank { "गणना के लिए कम-से-कम दो मान दर्ज करें।" }
                }
            }, modifier = Modifier.fillMaxWidth())
        }
        NovaGlassCard {
            Text("LED सीरीज़ रेज़िस्टर", color = colors.accent)
            OutlinedTextField(value = ledSupply, onValueChange = { ledSupply=it.take(20) }, placeholder = { Text("सप्लाई वोल्टेज (V)") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = ledForward, onValueChange = { ledForward=it.take(20) }, placeholder = { Text("LED फ़ॉरवर्ड वोल्टेज (V)") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = ledCurrent, onValueChange = { ledCurrent=it.take(20) }, placeholder = { Text("लक्षित करंट (mA)") }, modifier = Modifier.fillMaxWidth())
            NovaButton(text = "LED रेज़िस्टर की गणना करें", onClick = {
                val vs=ledSupply.toDoubleOrNull(); val vf=ledForward.toDoubleOrNull(); val ma=ledCurrent.toDoubleOrNull()
                val calculation = if (vs != null && vf != null && ma != null) EngineeringCalculations.ledSeriesResistor(vs, vf, ma) else null
                result = if (calculation != null) {
                    "आवश्यक रेज़िस्टेंस: ${fmt.format(calculation.resistanceOhms)} Ω\nन्यूनतम रेज़िस्टर पावर: ${fmt.format(calculation.resistorPowerWatts)} W\nअगला बड़ा मानक रेज़िस्टेंस और उचित पावर रेटिंग चुनें।"
                } else "सप्लाई वोल्टेज LED के फ़ॉरवर्ड वोल्टेज से अधिक होना चाहिए। करंट 0 से 1000 mA के बीच और सभी मान सीमित होने चाहिए।"
            }, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
        }
        NovaGlassCard {
            Text("रेज़िस्टिव वोल्टेज डिवाइडर", color = colors.accent)
            OutlinedTextField(value = dividerSupply, onValueChange = { dividerSupply=it.take(20) }, placeholder = { Text("इनपुट वोल्टेज (V)") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = topResistor, onValueChange = { topResistor=it.take(20) }, placeholder = { Text("ऊपरी रेज़िस्टर (Ω)") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = bottomResistor, onValueChange = { bottomResistor=it.take(20) }, placeholder = { Text("निचला रेज़िस्टर (Ω)") }, modifier = Modifier.fillMaxWidth())
            NovaButton(text = "वोल्टेज डिवाइडर की गणना करें", onClick = {
                val vin=dividerSupply.toDoubleOrNull(); val r1=topResistor.toDoubleOrNull(); val r2=bottomResistor.toDoubleOrNull()
                val calculation = if (vin != null && r1 != null && r2 != null) EngineeringCalculations.voltageDivider(vin, r1, r2) else null
                result = if (calculation != null) {
                    "बिना लोड आउटपुट: ${fmt.format(calculation.outputVolts)} V\nडिवाइडर करंट: ${fmt.format(calculation.currentAmps)} A\nकुल रेज़िस्टेंस: ${fmt.format(calculation.totalResistanceOhms)} Ω\nवास्तविक डिज़ाइन में लोड इम्पीडेंस शामिल करें; लोड जुड़ने पर आउटपुट घटेगा।"
                } else "सीमित इनपुट वोल्टेज और धनात्मक रेज़िस्टर मान दर्ज करें; कुल मान संख्यात्मक सीमा में होने चाहिए।"
            }, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
        }
        NovaGlassCard {
            Text("लोकल DC सर्किट सिम्युलेटर", color = colors.accent)
            Text("समर्थित: रेज़िस्टर (R), DC वोल्टेज स्रोत (V), DC करंट स्रोत (I), ग्राउंड नोड 0। यह सीमित DC ऑपरेटिंग-पॉइंट सॉल्वर है, ट्रांज़िएंट/AC SPICE नहीं।", color = colors.textSecondary)
            OutlinedTextField(value = circuitNetlist, onValueChange = { circuitNetlist = it.take(32_000) }, placeholder = { Text("SPICE-संगत DC नेटलिस्ट दर्ज करें") }, modifier = Modifier.fillMaxWidth(), minLines = 6)
            NovaButton(text = "लोकल DC सिमुलेशन चलाएँ", onClick = {
                result = CircuitDcSolver.solve(circuitNetlist).fold(
                    onSuccess = { solved ->
                        "DC ऑपरेटिंग पॉइंट\n" + solved.nodeVoltages.entries.joinToString("\n") { (node, volts) -> "V($node) = ${fmt.format(volts)} V" } +
                            if (solved.voltageSourceCurrents.isEmpty()) "" else "\n\nVoltage source currents\n" +
                                solved.voltageSourceCurrents.entries.joinToString("\n") { (name, amps) -> "I($name) = ${fmt.format(amps)} A" }
                    },
                    onFailure = { "सिमुलेशन विफल: ${it.message ?: "सर्किट अमान्य है"}" }
                )
            }, modifier = Modifier.fillMaxWidth())
            NovaButton(text = "सिमुलेशन नेटलिस्ट एक्सपोर्ट करें", onClick = {
                pendingNetlist = circuitNetlist
                netlistLauncher.launch("shraddha-dc-circuit.cir")
            }, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
        }
        NovaGlassCard {
            Text("सर्किट प्रोजेक्ट • SPICE नेटलिस्ट", color = colors.accent)
            OutlinedTextField(value = projectName, onValueChange = { projectName = it.take(80) }, placeholder = { Text("प्रोजेक्ट का नाम") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = seriesLedCount, onValueChange = { seriesLedCount = it.filter(Char::isDigit).take(2) }, placeholder = { Text("सीरीज़ LED की संख्या (1–10)") }, modifier = Modifier.fillMaxWidth())
            NovaButton(text = "SPICE नेटलिस्ट बनाएँ", onClick = {
                val vs=ledSupply.toDoubleOrNull(); val vf=ledForward.toDoubleOrNull(); val ma=ledCurrent.toDoubleOrNull(); val count=seriesLedCount.toIntOrNull()
                if (vs==null || vf==null || ma==null || count==null || count !in 1..10 || vf<0 || ma<=0 || vs<=count*vf) {
                    result = "नेटलिस्ट नहीं बनी: सप्लाई वोल्टेज कुल LED फ़ॉरवर्ड वोल्टेज से अधिक होना चाहिए और करंट/संख्या सही होनी चाहिए।"
                } else {
                    val calculation = EngineeringCalculations.ledSeriesResistor(vs, vf, ma, count)
                    if (calculation == null) {
                        result = "नेटलिस्ट नहीं बनी: गणना के मान समर्थित संख्यात्मक सीमा से बाहर हैं।"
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
                    result = "$count सीरीज़ LED के लिए नेटलिस्ट बनी। गणना किया गया रेज़िस्टर: ${fmt.format(r)} Ω। सामान्य डायोड मॉडल केवल उदाहरण है।"
                }
            }, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
            if (netlist.isNotBlank()) {
                Text(netlist, color = colors.textSecondary)
                NovaButton(text = ".CIR नेटलिस्ट एक्सपोर्ट करें", onClick = { netlistLauncher.launch(projectName.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifBlank { "circuit" } + ".cir") }, modifier = Modifier.fillMaxWidth())
                NovaButton(text = "सर्किट BOM CSV एक्सपोर्ट करें", onClick = {
                    val vs=ledSupply.toDoubleOrNull()
                    val vf=ledForward.toDoubleOrNull()
                    val ma=ledCurrent.toDoubleOrNull()
                    val count=seriesLedCount.toIntOrNull()
                    if (vs == null || vf == null || ma == null || count == null ||
                        count !in 1..10 || !vs.isFinite() || !vf.isFinite() || !ma.isFinite() ||
                        vf < 0.0 || ma <= 0.0 || vs <= count * vf) {
                        result = "BOM एक्सपोर्ट से पहले सभी LED मान सही दर्ज करके वैध नेटलिस्ट बनाएँ।"
                    } else {
                        val calculation = EngineeringCalculations.ledSeriesResistor(vs, vf, ma, count)
                        if (calculation == null) {
                            result = "गणना समर्थित संख्यात्मक सीमा से बाहर है; BOM एक्सपोर्ट रोक दिया गया।"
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
            Text("पैरामेट्रिक CAD • PCB एक्सपोर्ट", color = colors.accent)
            Text("संपादन योग्य OpenSCAD माउंटिंग प्लेट और KiCad-संगत कंपोनेंट प्लेसमेंट CSV बनाएँ। निर्माण से पहले माप, फ़ुटप्रिंट और क्लियरेंस जाँचें।", color = colors.textSecondary)
            OutlinedTextField(value = boardWidthMm, onValueChange = { boardWidthMm = it.take(12) }, placeholder = { Text("बोर्ड / प्लेट की चौड़ाई (mm)") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = boardHeightMm, onValueChange = { boardHeightMm = it.take(12) }, placeholder = { Text("बोर्ड / प्लेट की ऊँचाई (mm)") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = plateThicknessMm, onValueChange = { plateThicknessMm = it.take(12) }, placeholder = { Text("प्लेट की मोटाई (mm)") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = holeDiameterMm, onValueChange = { holeDiameterMm = it.take(12) }, placeholder = { Text("माउंटिंग होल का व्यास (mm)") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = holeOffsetMm, onValueChange = { holeOffsetMm = it.take(12) }, placeholder = { Text("होल सेंटर ऑफ़सेट (mm)") }, modifier = Modifier.fillMaxWidth())
            NovaButton(text = "OpenSCAD .SCAD एक्सपोर्ट करें", onClick = {
                val values = listOf(boardWidthMm, boardHeightMm, plateThicknessMm, holeDiameterMm, holeOffsetMm).map { it.toDoubleOrNull() }
                if (values.any { it == null }) {
                    result = "सही संख्यात्मक CAD माप दर्ज करें।"
                } else {
                    val generated = EngineeringExports.openScadMountingPlate(
                        values[0]!!, values[1]!!, values[2]!!, values[3]!!, values[4]!!
                    )
                    generated.onSuccess {
                        pendingNetlist = it
                        netlistLauncher.launch("shraddha-mounting-plate.scad")
                        result = "OpenSCAD source generated. Review tolerances before manufacturing."
                    }.onFailure { result = it.message ?: "CAD export failed." }
                }
            }, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
            NovaButton(text = "KiCad प्लेसमेंट CSV एक्सपोर्ट करें", onClick = {
                val width = boardWidthMm.toDoubleOrNull()
                val height = boardHeightMm.toDoubleOrNull()
                val count = seriesLedCount.toIntOrNull()
                if (width == null || height == null || count == null) {
                    result = "बोर्ड के सही माप और LED संख्या दर्ज करें।"
                } else {
                    EngineeringExports.kicadPlacementCsv(width, height, count).onSuccess {
                        exportText = it
                        exportLauncher.launch("shraddha-kicad-placement.csv")
                    }.onFailure { result = it.message ?: "PCB placement export failed." }
                }
            }, modifier = Modifier.fillMaxWidth())
        }
        NovaGlassCard {
            Text("गणना का परिणाम", color = colors.accent)
            Text(result, color = colors.textPrimary)
            NovaButton(text = "वर्कशीट CSV एक्सपोर्ट करें", onClick = {
                exportText = "Field,Value\nOhm voltage input,$voltage\nOhm resistance input,$resistance\nOhm current input,$current\nLED supply voltage,$ledSupply\nLED forward voltage,$ledForward\nLED target current mA,$ledCurrent\nDivider supply voltage,$dividerSupply\nDivider top resistance,$topResistor\nDivider bottom resistance,$bottomResistor\nResult,\"$result\"\n"
                exportLauncher.launch("shraddha-engineering-worksheet.csv")
            }, modifier = Modifier.fillMaxWidth())
        }
        Text("यह कार्यक्षेत्र लोकल प्रथम-स्तरीय विद्युत गणनाएँ करता है। यह SPICE, PCB रूटिंग, थर्मल सिमुलेशन, सुरक्षा समीक्षा या प्रमाणित इंजीनियरिंग डिज़ाइन नहीं है। निर्माण से पहले कंपोनेंट टॉलरेंस, पावर डिरेटिंग, लोड प्रभाव और लागू मानकों की जाँच करें।", color = colors.textSecondary)
    }
}
