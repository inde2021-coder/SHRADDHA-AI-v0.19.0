package `in`.shraddha.ai.biometric

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BiometricModelInstallerPolicyTest {
    @Test
    fun allowsOnlyPinnedHuggingFaceHttpsDeliveryHosts() {
        listOf(
            "https://huggingface.co/model/resolve/revision/file.onnx",
            "https://cdn-lfs.huggingface.co/file.onnx?signature=abc",
            "https://cdn-lfs-us-1.hf.co/file.onnx?signature=abc",
            "https://cdn-lfs-eu-1.hf.co/file.onnx?signature=abc",
            "https://cdn-lfs.hf.co/file.onnx?signature=abc",
            "https://cas-bridge.xethub.hf.co/file.onnx?signature=abc",
            "https://cas-server.xethub.hf.co/file.onnx?signature=abc",
            "https://cas-server.xethub-eu.hf.co/file.onnx?signature=abc",
            "https://transfer.xethub.hf.co/file.onnx?signature=abc",
            "https://transfer.xethub-eu.hf.co/file.onnx?signature=abc",
            "https://us.aws.cdn.hf.co/file.onnx?signature=abc",
            "https://us.gcp.cdn.hf.co/file.onnx?signature=abc"
        ).forEach { url ->
            assertTrue("Expected approved model host: $url", BiometricModelInstaller.isAllowedModelDownloadUrl(url))
        }
    }

    @Test
    fun rejectsInsecureLookalikeLocalAndCredentialBearingRedirects() {
        listOf(
            "http://huggingface.co/model.onnx",
            "https://huggingface.co.evil.example/model.onnx",
            "https://evil-huggingface.co/model.onnx",
            "https://user@huggingface.co/model.onnx",
            "https://huggingface.co:8443/model.onnx",
            "https://127.0.0.1/model.onnx",
            "https://localhost/model.onnx",
            "https://cas-server.xethub.hf.co.evil.example/model.onnx"
        ).forEach { url ->
            assertFalse("Unexpectedly accepted model host: $url", BiometricModelInstaller.isAllowedModelDownloadUrl(url))
        }
    }
}
