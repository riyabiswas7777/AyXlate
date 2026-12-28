package ayx.translate

import androidx.compose.runtime.mutableStateOf

/**
 * All 18 app UI languages matching WhatsAyX. "AyXlate" brand name is never translated.
 */
object Lang {
    val code = mutableStateOf("en")

    val languages: List<Pair<String, String>> = listOf(
        "en" to "English",
        "ru" to "Русский",
        "es" to "Español",
        "id" to "Bahasa Indonesia",
        "ar" to "العربية",
        "pl" to "Polski",
        "de" to "Deutsch",
        "fa" to "فارسی",
        "pt" to "Português",
        "hi" to "हिन्दी",
        "ur" to "اردو",
        "bn" to "বাংলা",
        "tr" to "Türkçe",
        "fr" to "Français",
        "it" to "Italiano",
        "zh" to "中文",
        "ro" to "Română",
        "nl" to "Nederlands",
    )

    private val table: Map<String, Map<String, String>> = mapOf(
        "ru" to mapOf(
            "Home" to "Главная", "Apps" to "Приложения", "Models" to "Модели", "Settings" to "Настройки",
            "Selected Apps" to "Выбранные приложения", "Language Models" to "Языковые модели",
            "Ad Unlock" to "Разблокировка", "Quick Translate" to "Быстрый перевод", "Updates" to "Обновления",
            "App Language" to "Язык приложения", "Appearance" to "Оформление", "Translation" to "Перевод",
            "Privacy" to "Конфиденциальность", "Watch ad to unlock" to "Смотреть рекламу",
            "Enable Accessibility" to "Включить спец. возможности", "Download" to "Скачать", "Delete" to "Удалить",
            "Active" to "Активно", "Setup needed" to "Нужна настройка", "Ready offline" to "Готово офлайн",
            "Unlocked" to "Открыто", "Locked" to "Закрыто", "Search apps" to "Поиск приложений",
            "Search languages" to "Поиск языков", "Done" to "Готово", "Translate" to "Перевести",
        ),
        "es" to mapOf(
            "Home" to "Inicio", "Apps" to "Apps", "Models" to "Modelos", "Settings" to "Ajustes",
            "Selected Apps" to "Apps seleccionadas", "Language Models" to "Modelos de idioma",
            "Ad Unlock" to "Desbloquear", "Quick Translate" to "Traducción rápida", "Updates" to "Actualizaciones",
            "App Language" to "Idioma de la app", "Appearance" to "Apariencia", "Translation" to "Traducción",
            "Privacy" to "Privacidad", "Watch ad to unlock" to "Ver anuncio para desbloquear",
            "Enable Accessibility" to "Activar accesibilidad", "Download" to "Descargar", "Delete" to "Eliminar",
            "Active" to "Activo", "Setup needed" to "Requiere configuración", "Ready offline" to "Listo sin conexión",
            "Unlocked" to "Desbloqueado", "Locked" to "Bloqueado", "Search apps" to "Buscar apps",
            "Search languages" to "Buscar idiomas", "Done" to "Listo", "Translate" to "Traducir",
        ),
        "hi" to mapOf(
            "Home" to "होम", "Apps" to "ऐप्स", "Models" to "मॉडल", "Settings" to "सेटिंग्स",
            "Selected Apps" to "चुने हुए ऐप्स", "Language Models" to "भाषा मॉडल",
            "Ad Unlock" to "ऐड अनलॉक", "Quick Translate" to "त्वरित अनुवाद", "Updates" to "अपडेट",
            "App Language" to "ऐप की भाषा", "Appearance" to "दिखावट", "Translation" to "अनुवाद",
            "Privacy" to "गोपनीयता", "Watch ad to unlock" to "अनलॉक करने के लिए विज्ञापन देखें",
            "Enable Accessibility" to "एक्सेसिबिलिटी चालू करें", "Download" to "डाउनलोड", "Delete" to "हटाएं",
            "Active" to "सक्रिय", "Setup needed" to "सेटअप ज़रूरी", "Ready offline" to "ऑफ़लाइन तैयार",
            "Unlocked" to "अनलॉक", "Locked" to "लॉक", "Search apps" to "ऐप्स खोजें",
            "Search languages" to "भाषाएं खोजें", "Done" to "हो गया", "Translate" to "अनुवाद करें",
        ),
        "id" to mapOf(
            "Home" to "Beranda", "Apps" to "Aplikasi", "Models" to "Model", "Settings" to "Setelan",
            "Selected Apps" to "Aplikasi dipilih", "Language Models" to "Model bahasa",
            "Ad Unlock" to "Buka dengan iklan", "Quick Translate" to "Terjemah cepat", "Updates" to "Pembaruan",
            "App Language" to "Bahasa aplikasi", "Appearance" to "Tampilan", "Translation" to "Terjemahan",
            "Privacy" to "Privasi", "Watch ad to unlock" to "Tonton iklan untuk membuka",
            "Enable Accessibility" to "Aktifkan aksesibilitas", "Download" to "Unduh", "Delete" to "Hapus",
            "Active" to "Aktif", "Setup needed" to "Perlu diatur", "Ready offline" to "Siap offline",
            "Unlocked" to "Terbuka", "Locked" to "Terkunci", "Search apps" to "Cari aplikasi",
            "Search languages" to "Cari bahasa", "Done" to "Selesai", "Translate" to "Terjemahkan",
        ),
        "ar" to mapOf(
            "Home" to "الرئيسية", "Apps" to "التطبيقات", "Models" to "النماذج", "Settings" to "الإعدادات",
            "Selected Apps" to "التطبيقات المحددة", "Language Models" to "نماذج اللغة",
            "Ad Unlock" to "فتح بالإعلان", "Quick Translate" to "ترجمة سريعة", "Updates" to "التحديثات",
            "App Language" to "لغة التطبيق", "Appearance" to "المظهر", "Translation" to "الترجمة",
            "Privacy" to "الخصوصية", "Watch ad to unlock" to "شاهد إعلانًا للفتح",
            "Enable Accessibility" to "تفعيل إمكانية الوصول", "Download" to "تنزيل", "Delete" to "حذف",
            "Active" to "نشط", "Setup needed" to "يتطلب إعدادًا", "Ready offline" to "جاهز دون اتصال",
            "Unlocked" to "مفتوح", "Locked" to "مقفل", "Search apps" to "بحث التطبيقات",
            "Search languages" to "بحث اللغات", "Done" to "تم", "Translate" to "ترجمة",
        ),
        "pl" to mapOf(
            "Home" to "Główna", "Apps" to "Aplikacje", "Models" to "Modele", "Settings" to "Ustawienia",
            "Selected Apps" to "Wybrane aplikacje", "Language Models" to "Modele języków",
            "Ad Unlock" to "Odblokuj", "Quick Translate" to "Szybkie tłumaczenie", "Updates" to "Aktualizacje",
            "App Language" to "Język aplikacji", "Appearance" to "Wygląd", "Translation" to "Tłumaczenie",
            "Privacy" to "Prywatność", "Watch ad to unlock" to "Obejrzyj reklamę",
            "Download" to "Pobierz", "Delete" to "Usuń", "Active" to "Aktywne", "Done" to "Gotowe",
        ),
        "de" to mapOf(
            "Home" to "Start", "Apps" to "Apps", "Models" to "Modelle", "Settings" to "Einstellungen",
            "Selected Apps" to "Ausgewählte Apps", "Language Models" to "Sprachmodelle",
            "Ad Unlock" to "Freischalten", "Quick Translate" to "Schnell übersetzen", "Updates" to "Updates",
            "App Language" to "App-Sprache", "Appearance" to "Design", "Translation" to "Übersetzung",
            "Privacy" to "Datenschutz", "Download" to "Laden", "Delete" to "Löschen", "Done" to "Fertig",
        ),
        "fa" to mapOf(
            "Home" to "خانه", "Apps" to "برنامه‌ها", "Models" to "مدل‌ها", "Settings" to "تنظیمات",
            "App Language" to "زبان برنامه", "Appearance" to "ظاهر", "Updates" to "به‌روزرسانی‌ها",
            "Download" to "دانلود", "Delete" to "حذف", "Done" to "تأیید", "Translate" to "ترجمه",
        ),
        "pt" to mapOf(
            "Home" to "Início", "Apps" to "Apps", "Models" to "Modelos", "Settings" to "Ajustes",
            "Selected Apps" to "Apps selecionados", "Language Models" to "Modelos de idioma",
            "Updates" to "Atualizações", "App Language" to "Idioma do app", "Appearance" to "Aparência",
            "Download" to "Baixar", "Delete" to "Excluir", "Done" to "Concluído", "Translate" to "Traduzir",
        ),
        "ur" to mapOf(
            "Home" to "ہوم", "Apps" to "ایپس", "Models" to "ماڈلز", "Settings" to "سیٹنگز",
            "App Language" to "ایپ کی زبان", "Appearance" to "ظاہری شکل", "Updates" to "اپ ڈیٹس",
            "Download" to "ڈاؤن لوڈ", "Delete" to "حذف کریں", "Done" to "مکمل", "Translate" to "ترجمہ کریں",
        ),
        "bn" to mapOf(
            "Home" to "হোম", "Apps" to "অ্যাপস", "Models" to "মডেল", "Settings" to "সেটিংস",
            "Selected Apps" to "নির্বাচিত অ্যাপস", "Language Models" to "ভাষার মডেল",
            "Updates" to "আপডেট", "App Language" to "অ্যাপের ভাষা", "Appearance" to "চেহারা",
            "Download" to "ডাউনলোড", "Delete" to "মুছুন", "Done" to "সম্পন্ন", "Translate" to "অনুবাদ করুন",
        ),
        "tr" to mapOf(
            "Home" to "Ana Sayfa", "Apps" to "Uygulamalar", "Models" to "Modeller", "Settings" to "Ayarlar",
            "App Language" to "Uygulama dili", "Appearance" to "Görünüm", "Updates" to "Güncellemeler",
            "Download" to "İndir", "Delete" to "Sil", "Done" to "Tamam", "Translate" to "Çevir",
        ),
        "fr" to mapOf(
            "Home" to "Accueil", "Apps" to "Apps", "Models" to "Modèles", "Settings" to "Paramètres",
            "Selected Apps" to "Apps sélectionnées", "Language Models" to "Modèles de langue",
            "Updates" to "Mises à jour", "App Language" to "Langue de l'app", "Appearance" to "Apparence",
            "Download" to "Télécharger", "Delete" to "Supprimer", "Done" to "Terminé", "Translate" to "Traduire",
        ),
        "it" to mapOf(
            "Home" to "Home", "Apps" to "App", "Models" to "Modelli", "Settings" to "Impostazioni",
            "App Language" to "Lingua app", "Appearance" to "Aspetto", "Updates" to "Aggiornamenti",
            "Download" to "Scarica", "Delete" to "Elimina", "Done" to "Fatto", "Translate" to "Traduci",
        ),
        "zh" to mapOf(
            "Home" to "首页", "Apps" to "应用", "Models" to "模型", "Settings" to "设置",
            "Selected Apps" to "已选应用", "Language Models" to "语言模型",
            "Ad Unlock" to "观看广告解锁", "Quick Translate" to "快速翻译", "Updates" to "更新",
            "App Language" to "应用语言", "Appearance" to "外观", "Translation" to "翻译",
            "Privacy" to "隐私", "Download" to "下载", "Delete" to "删除", "Done" to "完成", "Translate" to "翻译",
        ),
        "ro" to mapOf(
            "Home" to "Acasă", "Apps" to "Aplicații", "Models" to "Modele", "Settings" to "Setări",
            "App Language" to "Limba aplicației", "Appearance" to "Aspect", "Updates" to "Actualizări",
            "Download" to "Descarcă", "Delete" to "Șterge", "Done" to "Gata", "Translate" to "Tradu",
        ),
        "nl" to mapOf(
            "Home" to "Start", "Apps" to "Apps", "Models" to "Modellen", "Settings" to "Instellingen",
            "App Language" to "App-taal", "Appearance" to "Uiterlijk", "Updates" to "Updates",
            "Download" to "Downloaden", "Delete" to "Verwijderen", "Done" to "Klaar", "Translate" to "Vertalen",
        ),
    )

    fun t(key: String): String {
        val c = code.value
        if (c == "en") return key
        return table[c]?.get(key) ?: key
    }

    fun currentName(): String = languages.firstOrNull { it.first == code.value }?.second ?: "English"
}
