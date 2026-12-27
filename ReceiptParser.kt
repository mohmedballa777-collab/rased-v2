package com.future.rased

import org.json.JSONObject
import java.util.Locale

object ReceiptParser {

    data class ParsedReceipt(
        val isReceipt: Boolean,
        val bankName: String,
        val transactionType: String,
        val amount: Double,
        val currency: String,
        val fees: Double,
        val date: String,
        val time: String,
        val referenceNumber: String,
        val senderName: String,
        val senderAccount: String,
        val recipientName: String,
        val recipientAccount: String,
        val status: String,
        val notes: String,
        val rawOcrText: String,
        val confidence: Double,
        val reviewRequired: Boolean,
        val reviewReason: String
    ) {
        fun toJson(imageDataUrl: String? = null, sha256: String = ""): JSONObject {
            return JSONObject().apply {
                put("isReceipt", isReceipt)
                put("bankName", bankName)
                put("transactionType", transactionType)
                put("amount", amount)
                put("currency", currency)
                put("fees", fees)
                put("date", date)
                put("time", time)
                put("referenceNumber", referenceNumber)
                put("senderName", senderName)
                put("senderAccount", senderAccount)
                put("recipientName", recipientName)
                put("recipientAccount", recipientAccount)
                put("status", status)
                put("notes", notes)
                put("notesOriginal", notes)
                put("rawOcrText", rawOcrText)
                put("confidence", confidence)
                put("reviewRequired", reviewRequired)
                put("reviewReason", reviewReason)
                put("sha256", sha256)
                if (imageDataUrl != null) put("imageDataUrl", imageDataUrl)
            }
        }
    }

    private val bankPatterns = listOf(
        "بنكك (Bankak)" to listOf("bankak", "بنكك", "bank of khartoum", "بنك الخرطوم", "bok"),
        "فوري (Fawry)" to listOf("fawry", "فوري"),
        "بنك فيصل الإسلامي" to listOf("faisal islamic", "بنك فيصل", "فيصل الإسلامي", "fib"),
        "بنك أمدرمان الوطني" to listOf("omdurman national", "بنك أمدرمان", "بنك امدرمان", "امدرمان الوطني", "onb"),
        "بنك السلام" to listOf("alsalam bank", "بنك السلام", "al salam"),
        "البنك الزراعي السوداني" to listOf("agricultural bank", "البنك الزراعي"),
        "البنك السوداني الفرنسي" to listOf("sudanese french", "السوداني الفرنسي"),
        "بنك البركة" to listOf("albaraka", "al baraka", "بنك البركة"),
        "بنك التضامن الإسلامي" to listOf("tadamon", "بنك التضامن")
    )

    private val receiptKeywords = listOf(
        "amount", "المبلغ", "transaction", "تحويل", "transfer", "reference", "المرجع",
        "رقم العملية", "successful", "ناجحة", "تمت العملية", "receipt", "إيصال", "ايصال",
        "account", "حساب", "المرسل", "المستلم", "fees", "الرسوم", "sdg", "usd", "جنيه", "دولار"
    )

    fun normalizeDigits(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            when (ch) {
                '٠', '۰' -> sb.append('0')
                '١', '۱' -> sb.append('1')
                '٢', '۲' -> sb.append('2')
                '٣', '۳' -> sb.append('3')
                '٤', '۴' -> sb.append('4')
                '٥', '۵' -> sb.append('5')
                '٦', '۶' -> sb.append('6')
                '٧', '۷' -> sb.append('7')
                '٨', '۸' -> sb.append('8')
                '٩', '۹' -> sb.append('9')
                '٫' -> sb.append('.')
                '٬' -> sb.append(',')
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun parse(rawText: String): ParsedReceipt {
        val text = rawText.trim()
        val norm = normalizeDigits(text)
        val lower = norm.lowercase(Locale.ROOT)
        val lines = norm.lines().map { it.trim() }.filter { it.isNotEmpty() }

        // 1. Detect Bank
        var bankName = "غير معروف"
        for ((official, keys) in bankPatterns) {
            if (keys.any { lower.contains(it.lowercase(Locale.ROOT)) }) {
                bankName = official
                break
            }
        }

        // Check if image looks like a financial receipt at all
        val keywordHits = receiptKeywords.count { lower.contains(it) }
        val looksLikeReceipt = (bankName != "غير معروف") || keywordHits >= 2
        if (!looksLikeReceipt) {
            return ParsedReceipt(
                isReceipt = false, bankName = "غير معروف", transactionType = "",
                amount = 0.0, currency = "", fees = 0.0, date = "", time = "",
                referenceNumber = "", senderName = "", senderAccount = "",
                recipientName = "", recipientAccount = "", status = "غير معروفة",
                notes = "", rawOcrText = text, confidence = 0.1,
                reviewRequired = true, reviewReason = "لا يبدو كإيصال مالي"
            )
        }

        // 2. Detect Currency (never guess!)
        val currency = when {
            Regex("""\bSDG\b|جنيه|ج\.س|س\.ج|Ls""", RegexOption.IGNORE_CASE).containsMatchIn(norm) -> "SDG"
            Regex("""\bUSD\b|دولار|\$""", RegexOption.IGNORE_CASE).containsMatchIn(norm) -> "USD"
            Regex("""\bSAR\b|ريال سعودي""", RegexOption.IGNORE_CASE).containsMatchIn(norm) -> "SAR"
            Regex("""\bAED\b|درهم""", RegexOption.IGNORE_CASE).containsMatchIn(norm) -> "AED"
            Regex("""\bEGP\b|جنيه مصري""", RegexOption.IGNORE_CASE).containsMatchIn(norm) -> "EGP"
            else -> ""
        }

        // 3. Extract Amount
        val amount = extractLabeledNumber(
            lines,
            listOf("المبلغ", "قيمة العملية", "مبلغ التحويل", "amount", "total amount", "value", "total")
        ) ?: extractCurrencyAdjacentNumber(norm)

        // 4. Extract Fees
        val fees = extractLabeledNumber(
            lines,
            listOf("الرسوم", "عمولة", "رسوم", "fees", "fee", "commission", "charges")
        ) ?: 0.0

        // 5. Extract Reference Number
        val ref = extractLabeledValue(
            lines,
            listOf("رقم المرجع", "رقم العملية", "المرجع", "transaction id", "trx id", "ref no", "reference", "ref", "id")
        ).replace(Regex("""[^\w\-]"""), "")

        // 6. Extract Date & Time
        val dateMatch = Regex("""(\d{4}[-/]\d{1,2}[-/]\d{1,2})|(\d{1,2}[-/]\d{1,2}[-/]\d{4})""").find(norm)
        val dateStr = dateMatch?.value?.let { normalizeDate(it) } ?: ""
        val timeMatch = Regex("""\b([01]?\d|2[0-3]):([0-5]\d)(?::[0-5]\d)?\b""").find(norm)
        val timeStr = timeMatch?.value?.take(5) ?: ""

        // 7. Extract Names & Accounts
        val senderName = extractLabeledValue(
            lines,
            listOf("اسم المرسل", "من حساب", "المرسل", "from name", "sender name", "sender")
        )
        val senderAccount = extractAccountNear(
            lines,
            listOf("حساب المرسل", "من رقم", "من حساب", "from account", "sender account", "from")
        )
        val recipientName = extractLabeledValue(
            lines,
            listOf("اسم المستلم", "المستفيد", "المستلم", "إلى", "الى", "beneficiary", "recipient name", "recipient", "to name")
        )
        val recipientAccount = extractAccountNear(
            lines,
            listOf("حساب المستلم", "رقم الحساب", "حساب المستفيد", "to account", "beneficiary account", "account number", "account no")
        )

        // 8. Extract Notes / Description
        val notes = extractLabeledValue(
            lines,
            listOf("الملاحظات", "ملاحظات", "الوصف", "البيان", "comment", "notes", "note", "description", "remarks")
        )

        // 9. Detect Status
        val status = when {
            Regex("""ناجحة|تمت العملية|تم التحويل|successful|success|completed|approved""", RegexOption.IGNORE_CASE).containsMatchIn(norm) -> "ناجحة"
            Regex("""فاشلة|مرفوضة|failed|declined|rejected|error""", RegexOption.IGNORE_CASE).containsMatchIn(norm) -> "فاشلة"
            Regex("""معلقة|قيد التنفيذ|pending|processing""", RegexOption.IGNORE_CASE).containsMatchIn(norm) -> "معلقة"
            else -> "غير معروفة"
        }

        // 10. Detect Transaction Type
        val txType = when {
            Regex("""فاتورة|bill|payment|سداد|دفع""", RegexOption.IGNORE_CASE).containsMatchIn(norm) -> "دفع"
            Regex("""سحب|withdraw""", RegexOption.IGNORE_CASE).containsMatchIn(norm) -> "سحب"
            Regex("""إيداع|ايداع|deposit""", RegexOption.IGNORE_CASE).containsMatchIn(norm) -> "إيداع"
            Regex("""محفظة|wallet|fawry|فوري""", RegexOption.IGNORE_CASE).containsMatchIn(norm) -> "محفظة إلكترونية"
            else -> "تحويل بنكي"
        }

        // 11. Compute confidence & review reasons strictly without guessing
        val reasons = mutableListOf<String>()
        var score = 0.0
        if (bankName != "غير معروف") score += 0.30 else reasons.add("البنك غير معروف")
        if (amount > 0.0) score += 0.30 else reasons.add("المبلغ غير واضح")
        if (currency.isNotEmpty()) score += 0.20 else reasons.add("العملة غير واضحة")
        if (ref.isNotEmpty()) score += 0.10
        if (dateStr.isNotEmpty()) score += 0.10
        if (status == "غير معروفة") reasons.add("حالة العملية غير واضحة")

        val reviewRequired = reasons.isNotEmpty() || score < 0.70

        return ParsedReceipt(
            isReceipt = true,
            bankName = bankName,
            transactionType = txType,
            amount = amount,
            currency = currency,
            fees = fees,
            date = dateStr,
            time = timeStr,
            referenceNumber = ref,
            senderName = senderName,
            senderAccount = senderAccount,
            recipientName = recipientName,
            recipientAccount = recipientAccount,
            status = status,
            notes = notes,
            rawOcrText = text,
            confidence = score.coerceIn(0.0, 1.0),
            reviewRequired = reviewRequired,
            reviewReason = reasons.joinToString(" • ")
        )
    }

    private fun extractLabeledValue(lines: List<String>, labels: List<String>): String {
        for (i in lines.indices) {
            val line = lines[i]
            val lower = line.lowercase(Locale.ROOT)
            for (lbl in labels) {
                val idx = lower.indexOf(lbl.lowercase(Locale.ROOT))
                if (idx >= 0) {
                    val after = line.substring(idx + lbl.length)
                        .trimStart(' ', ':', '-', '=', '•', '|', '\t')
                        .trim()
                    if (after.isNotEmpty()) return after
                    if (i + 1 < lines.size) return lines[i + 1].trim()
                }
            }
        }
        return ""
    }

    private fun extractLabeledNumber(lines: List<String>, labels: List<String>): Double? {
        val valStr = extractLabeledValue(lines, labels)
        if (valStr.isNotEmpty()) {
            val num = parseFirstNumber(valStr)
            if (num != null && num > 0) return num
        }
        return null
    }

    private fun extractCurrencyAdjacentNumber(norm: String): Double {
        val m = Regex("""(\d{1,3}(?:,\d{3})+|\d+)(?:\.\d{1,2})?\s*(?:SDG|USD|SAR|AED|EGP|جنيه|دولار)""", RegexOption.IGNORE_CASE).find(norm)
            ?: Regex("""(?:SDG|USD|SAR|AED|EGP)\s*(\d{1,3}(?:,\d{3})+|\d+)(?:\.\d{1,2})?""", RegexOption.IGNORE_CASE).find(norm)
        if (m != null) {
            return parseFirstNumber(m.value) ?: 0.0
        }
        return 0.0
    }

    private fun extractAccountNear(lines: List<String>, labels: List<String>): String {
        val valStr = extractLabeledValue(lines, labels)
        if (valStr.isNotEmpty()) {
            val m = Regex("""\d[\d\s\-]{5,24}\d""").find(valStr)
            if (m != null) return m.value.replace(Regex("""\s+"""), "")
        }
        return ""
    }

    private fun parseFirstNumber(str: String): Double? {
        val m = Regex("""\d{1,3}(?:,\d{3})*(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?""").find(str) ?: return null
        return m.value.replace(",", "").toDoubleOrNull()
    }

    private fun normalizeDate(raw: String): String {
        val clean = raw.replace('/', '-')
        val parts = clean.split('-')
        if (parts.size != 3) return raw
        return if (parts[0].length == 4) {
            "${parts[0]}-${parts[1].padStart(2, '0')}-${parts[2].padStart(2, '0')}"
        } else {
            "${parts[2]}-${parts[1].padStart(2, '0')}-${parts[0].padStart(2, '0')}"
        }
    }
}
