# SHRADDHA AI — निजी WhatsApp Web कनेक्शन

## वर्तमान implementation

SHRADDHA में private WhatsApp connection का सुरक्षित रास्ता Windows PC Companion के visible browser workspace से है। यह Baileys/अनधिकृत headless WhatsApp session नहीं बनाता और न ही WhatsApp credentials या browser cookies को backend/Render पर भेजता है।

1. Windows PC Companion में General Website Workspace खोलें।
2. केवल आधिकारिक `https://web.whatsapp.com` खोलें।
3. QR code को WhatsApp मोबाइल ऐप से स्वयं scan करके login करें। QR/session को किसी के साथ साझा न करें।
4. Login के बाद visible workspace में सही chat खोलें।
5. SHRADDHA command पहले recipient और exact message का preview बनाए; send तभी हो जब user explicit confirmation दे।
6. Adapter exact unique recipient, active chat header और composer value जाँचता है। Send के बाद message count बढ़ना, composer खाली होना और sent indicator मिलना जरूरी है।
7. Result अस्पष्ट हो तो workflow रुकता है; duplicate से बचने के लिए automatic retry नहीं होता।

## सुरक्षा सीमाएँ

- WhatsApp login QR और session स्थानीय PC के visible browser profile में रहते हैं।
- Render backend को WhatsApp Web cookies, QR, session keys या message history नहीं मिलती।
- केवल एक स्पष्ट recipient और user-approved exact message भेजा जा सकता है।
- Bulk messaging, unsolicited messaging, group blasting, scraping, auto-joining, arbitrary plugin execution और shell/eval commands इस integration का हिस्सा नहीं हैं।
- User को WhatsApp की लागू Terms, recipient consent और स्थानीय कानूनों का पालन करना होगा।
- WhatsApp Web UI बदलने पर selectors fail-closed हो सकते हैं; ऐसी स्थिति में manual review आवश्यक है।

## क्या अभी बाकी है

यह browser adapter और universal capability registry में उपलब्ध है; लेकिन end-to-end Windows PC Companion runtime से वास्तविक WhatsApp Web login, preview-confirm-send flow और physical-device acceptance test अभी इस PR में प्रमाणित नहीं हैं। इसीलिए इसे production-ready या live-connected नहीं बताया जा रहा। Baileys QR pairing, always-on Render session service और background receiving को इस PR में शामिल नहीं किया गया है।
