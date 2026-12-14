from pydantic import BaseModel, Field


class SpeechRequest(BaseModel):
    text: str = Field(min_length=1, max_length=6000)
    # Language is mandatory: never silently route missing or unsupported speech
    # to the Hindi or English model.
    language: str = Field(pattern="^(hi|en)$")
    voice: str = Field(default="shraddha", max_length=80)
    format: str = "pcm_s16le"
    sample_rate: int = 24000
    channels: int = 1
