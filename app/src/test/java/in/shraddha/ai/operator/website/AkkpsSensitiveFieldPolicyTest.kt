package `in`.shraddha.ai.operator.website

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AkkpsSensitiveFieldPolicyTest {
    @Test
    fun rejectsCredentialAndVerificationTypesAndLabels() {
        for (type in listOf("password", "hidden", "file")) {
            assertTrue(AkkpsSensitiveFieldPolicy.isSensitive(type, "Field"))
        }
        for (label in listOf("Password", "OTP", "One-time code", "PIN", "CVV", "CAPTCHA",
            "Security Code", "Verification Code", "Recovery Phrase", "API Key", "Access Token", "Bearer Token", "Private Key", "Client Secret", "Refresh Token", "Seed Phrase", "Two-factor Authentication", "MFA", "पासवर्ड", "ओटीपी", "पिन", "कैप्चा",
            "सुरक्षा कोड", "सत्यापन कोड", "गुप्त कुंजी", "बैंक खाता", "बँक खाते", "पेमेंट PIN",
            "यूपीआई", "कार्ड नंबर", "वॉलेट")) {
            assertTrue(label, AkkpsSensitiveFieldPolicy.isSensitive("text", label))
        }
    }

    @Test
    fun excludesFarmerPersonalIdentifiersFromAiVisibleInventory() {
        for (label in listOf(
            "Aadhaar Number", "Aadhar Number", "Aadhaar Front", "Aadhaar Back",
            "PAN Number", "National ID", "Identity Number", "Farmer ID",
            "Registration Number", "Phone Number", "Mobile Number", "Voter ID",
            "Driving Licence", "आधार नंबर", "मोबाइल नंबर", "फोन", "किसान आईडी",
            "पंजीयन क्रमांक", "पंजीकरण संख्या", "मतदाता पहचान"
        )) {
            assertTrue(label, AkkpsSensitiveFieldPolicy.isSensitive("text", label))
        }
    }

    @Test
    fun permitsOrdinaryFarmerAndPlotFields() {
        for (label in listOf("Farmer Name", "Village", "Survey Number", "Plot Area", "Rice Variety")) {
            assertFalse(label, AkkpsSensitiveFieldPolicy.isSensitive("text", label))
        }
    }
}
