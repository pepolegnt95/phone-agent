package com.phoneuse.i18n

/**
 * Arabic for the API-keys page and model/key management (v4). Keys are the exact English strings
 * passed to [tr]; provider names, API and model ids stay in English on purpose.
 */
internal val arabicKeys: Map<String, String> = mapOf(
    "API keys" to "مفاتيح API",
    "Several keys per provider, automatic rotation and fallback" to "مفاتيح كتير لكل مزود، تبديل تلقائي ومزود احتياطي",
    "Keys stay encrypted on this phone and are only shown masked. Add several keys per provider: when one hits its limit, the next one takes over automatically." to
        "المفاتيح بتفضل مشفرة على الموبايل ده وبتظهر مخفية بس. ضيف مفاتيح كتير لكل مزود: لما واحد يوصل لحدّه، اللي بعده بيكمل تلقائيًا.",
    "Active now:" to "الشغال دلوقتي:",
    "Loading…" to "بيحمّل…",
    "Rotation and fallback" to "التبديل والاحتياطي",
    "Rotate keys automatically" to "تبديل المفاتيح تلقائيًا",
    "On rate limit, quota or a refused key, try the next key, then the fallback provider." to
        "عند حد المعدل أو انتهاء الحصة أو رفض مفتاح، جرّب المفتاح اللي بعده وبعدين المزود الاحتياطي.",
    "Fallback provider" to "المزود الاحتياطي",
    "None" to "مفيش",
    "Used when every key of the main provider fails." to "بيتستخدم لما كل مفاتيح المزود الأساسي تفشل.",
    "Fallback model (optional)" to "نموذج الاحتياطي (اختياري)",
    "Provider default" to "الافتراضي للمزود",
    "Save" to "حفظ",
    "Free tier" to "طبقة مجانية",
    "No keys yet." to "لسه مفيش مفاتيح.",
    "Get one at" to "هات مفتاح من",
    "Active" to "الشغال",
    "Resting" to "بيستريح",
    "Test connection" to "اختبار الاتصال",
    "Testing…" to "بيختبر…",
    "Use first" to "استخدمه الأول",
    "Edit" to "تعديل",
    "Delete" to "حذف",
    "Add a key" to "ضيف مفتاح",
    "Export and import" to "تصدير واستيراد",
    "Export copies your key settings without the keys themselves. Import reads a file like that back." to
        "التصدير بينسخ إعدادات المفاتيح من غير المفاتيح نفسها. والاستيراد بيقرأ ملف زي ده ويرجّعه.",
    "Export without keys" to "تصدير من غير مفاتيح",
    "Import" to "استيراد",
    "Export with keys…" to "تصدير بالمفاتيح…",
    "Copied without keys. Paste it wherever you keep backups." to "اتنسخ من غير مفاتيح. الصقه في مكان النسخ الاحتياطي بتاعك.",
    "Export with keys?" to "تصدّر بالمفاتيح؟",
    "Copy with keys" to "انسخ بالمفاتيح",
    "Copied with keys. Anyone who gets this text can use your keys — keep it private." to
        "اتنسخ بالمفاتيح. أي حد يوصله النص ده يقدر يستخدم مفاتيحك — خليه خاص.",
    "This copies your actual API keys as plain text. Anyone who gets the text can spend your quota. Only do this for a backup you control." to
        "ده بينسخ مفاتيح API الحقيقية كنص مكشوف. أي حد يوصله النص يقدر يصرف حصتك. اعمل كده بس لنسخة احتياطية تحت سيطرتك.",
    "Import key settings" to "استيراد إعدادات المفاتيح",
    "Paste the exported text" to "الصق النص المُصدَّر",
    "That text is not a key-settings export." to "النص ده مش تصدير إعدادات مفاتيح.",
    "Imported." to "تم الاستيراد.",
    "Edit key" to "تعديل المفتاح",
    "Label" to "الاسم",
    "e.g. Main key, Backup 1" to "مثال: المفتاح الأساسي، احتياطي 1",
    "API key" to "مفتاح API",
    "Server address (base URL)" to "عنوان السيرفر (Base URL)",
    "Model for this key (optional)" to "نموذج المفتاح ده (اختياري)",
    "Same as the app" to "زي التطبيق",
    "Stored encrypted on this phone only. Never share a key in chat or screenshots." to
        "بيتخزن مشفر على الموبايل ده بس. ما تشاركش مفتاح في شات أو سكرين شوت أبدًا.",
    // Connection test results
    "Connected. The key works." to "اتصل. المفتاح شغال.",
    "Models found:" to "نماذج لقيناها:",
    "Enter the server address first." to "دخّل عنوان السيرفر الأول.",
    "Couldn't reach the provider. Check your internet connection." to "مش قادر يوصل للمزود. اتأكد من النت.",
    "The provider refused this key. Check that it is copied in full and belongs to this provider." to
        "المزود رفض المفتاح ده. اتأكد إنه منسوخ كامل وإنه بتاع المزود ده.",
    "The key works but is rate limited right now. Try again in a few minutes." to
        "المفتاح شغال بس واصل لحد المعدل دلوقتي. جرّب بعد كام دقيقة.",
    "This key's quota or balance is used up." to "حصة المفتاح ده أو رصيده خلص.",
    "Connection failed. Check the server address and your internet connection." to
        "الاتصال فشل. اتأكد من عنوان السيرفر والنت.",
    "Check your API key" to "اتأكد من مفتاح API بتاعك",
)
