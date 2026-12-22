# SHRADDHA AI — Android WhatsApp handoff

## मोबाइल में उपयोग

1. Android पर SHRADDHA AI खोलें।
2. ऐप का WhatsApp compose shortcut/deep link `shraddha://whatsapp/compose` खोलें।
3. WhatsApp संदेश composer में WhatsApp channel चुनें।
4. पूरा country-code सहित नंबर (जैसे `+91XXXXXXXXXX`) या Contacts से नंबर चुनें।
5. संदेश लिखें या voice input से बोलें।
6. SHRADDHA के review screen पर recipient और पूरा संदेश जाँचकर पुष्टि करें।
7. WhatsApp खुलेगा; वहाँ recipient और prefilled draft दोबारा जाँचें और स्वयं Send दबाएँ।

## सुरक्षा और सीमाएँ

- यह Android native handoff है; WhatsApp app/official wa.me link खुलता है।
- SHRADDHA संदेश को अपने-आप नहीं भेजता और WhatsApp account/session/OTP/QR नहीं पढ़ता।
- संदेश भेजने से पहले WhatsApp में user का अंतिम tap आवश्यक है।
- यह WhatsApp inbox पढ़ने, background receiving, read receipts, group automation या bulk messaging का implementation नहीं है।
- Windows PC Companion का visible WhatsApp Web flow अलग रहता है।
- Android device पर installed WhatsApp app और network उपलब्ध होना चाहिए। यदि WhatsApp installed नहीं है, Android chooser compatible app/browser दिखा सकता है।

## Deep link

`shraddha://whatsapp/compose` केवल composer खोलता है। Recipient या message deep link से स्वीकार नहीं किए जाते; इससे untrusted links किसी को संदेश prefill/send नहीं कर सकते।
