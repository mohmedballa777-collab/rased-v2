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
        "amount", "المبلغ", "transaction", "trx. id", "trx id", "تحويل", "transfer",
        "reference", "المرجع", "رقم العملية", "successful", "success", "ناجحة", "تمت العملية",
        "receipt", "إيصال", "ايصال", "account", "حساب", "المرسل", "المستلم",
        "fees", "الرسوم", "sdg", "usd", "جنيه", "دولار", "comment"
    )

    private val monthMap = mapOf(
        "jan" to "01", "feb" to "02", "mar" to "03", "apr" to "04",
        "may" to "05", "jun" to "06", "jul" to "07", "aug" to "08",
        "sep" to "09", "oct" to "10", "nov" to "11", "dec" to "12"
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

        // 1. Bank Detection
        var bankName = "غير معروف"
        for ((official, keys) in bankPatterns) {
            if (keys.any { lower.contains(it.lowercase(Locale.ROOT)) }) {
                bankName = official
                break
            }
        }

        val keywordHits = receiptKeywords.count { lower.contains(it) }
        val hasAccountPattern = Regex("""\b\d{4}\s+\d{4}\s+\d{4}\s+\d{4}\b""").containsMatchIn(norm)
        val looksLikeReceipt = (bankName != "غير معروف") || keywordHits >= 2 || hasAccountPattern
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

        // 2. Currency (strict — never fabricate)
        val currency = when {
            Regex("""\bSDG\b|جنيه|ج\.س|س\.ج|\bLs\b""", RegexOption.IGNORE_CASE).containsMatchIn(norm) -> "SDG"
            Regex("""\bUSD\b|دولار|\$""", RegexOption.IGNORE_CASE).containsMatchIn(norm) -> "USD"
            Regex("""\bSAR\b|ريال سعودي""", RegexOption.IGNORE_CASE).containsMatchIn(norm) -> "SAR"
            Regex("""\bAED\b|درهم""", RegexOption.IGNORE_CASE).containsMatchIn(norm) -> "AED"
            Regex("""\bEGP\b|جنيه مصري""", RegexOption.IGNORE_CASE).containsMatchIn(norm) -> "EGP"
            else -> ""
        }

        // 3. Reference / Trx ID (labeled OR standalone 8-16 digit ID line like Bankak's 20191309111)
        var ref = extractLabeledValue(
            lines,
            listOf("رقم المرجع", "رقم العملية", "المرجع", "transaction id", "trx. id", "trx id", "ref no", "reference", "ref")
        ).replace(Regex("""[^\w\-]"""), "")
        if (ref.isEmpty() || ref.equals("Date", true) || ref.equals("Trx", true) || !ref.any { it.isDigit() }) {
            val standaloneId = lines.firstOrNull { Regex("""^\d{8,18}$""").matches(it) }
            if (standaloneId != null) ref = standaloneId
        }

        // 4. Date & Time (supports 26-Dec-2026 21:57:22, yyyy-MM-dd, dd/MM/yyyy)
        val dateStr = extractDate(norm)
        val timeMatch = Regex("""\b([01]?\d|2[0-3]):([0-5]\d)(?::[0-5]\d)?\b""").find(norm)
        val timeStr = timeMatch?.value?.take(5) ?: ""

        // 5. Transaction Type
        var txType = extractLabeledValue(lines, listOf("نوع العملية", "trx. type", "trx type", "transaction type"))
        if (txType.isEmpty() || isLabelNoise(txType)) {
            txType = when {
                lower.contains("other account fund transfer") -> "تحويل لحساب آخر"
                lower.contains("own account") -> "تحويل بين حساباتك"
                Regex("""فاتورة|bill|payment|سداد|دفع""", RegexOption.IGNORE_CASE).containsMatchIn(norm) -> "دفع"
                Regex("""سحب|withdraw""", RegexOption.IGNORE_CASE).containsMatchIn(norm) -> "سحب"
                Regex("""إيداع|ايداع|deposit""", RegexOption.IGNORE_CASE).containsMatchIn(norm) -> "إيداع"
                Regex("""محفظة|wallet|fawry|فوري""", RegexOption.IGNORE_CASE).containsMatchIn(norm) -> "محفظة إلكترونية"
                else -> "تحويل بنكي"
            }
        }

        // 6. Amount (labeled -> currency adjacent -> standalone decimal amount like 420000.00)
        var amount = extractLabeledNumber(
            lines,
            listOf("المبلغ", "قيمة العملية", "مبلغ التحويل", "amount", "total amount", "value", "total")
        ) ?: 0.0
        if (amount <= 0.0) amount = extractCurrencyAdjacentNumber(norm)
        if (amount <= 0.0) {
            val decLine = lines.firstOrNull { Regex("""^\d{1,3}(?:,?\d{3})*\.\d{2}$""").matches(it) }
            if (decLine != null) amount = decLine.replace(",", "").toDoubleOrNull() ?: 0.0
        }

        // 7. Fees
        val fees = extractLabeledNumber(
            lines,
            listOf("الرسوم", "عمولة", "رسوم", "fees", "fee", "commission", "charges")
        ) ?: 0.0

        // 8. Accounts (16-digit Bankak pattern first, then labeled fallback)
        val spacedAccounts = Regex("""\b\d{4}\s+\d{4}\s+\d{4}\s+\d{4}\b""")
            .findAll(norm).map { it.value.trim() }.toList()

        var senderAccount = if (spacedAccounts.size >= 1) spacedAccounts[0] else extractAccountNear(
            lines, listOf("حساب المرسل", "من رقم", "من حساب", "from account", "sender account", "from")
        )
        var recipientAccount = if (spacedAccounts.size >= 2) spacedAccounts[1] else extractAccountNear(
            lines, listOf("حساب المستلم", "رقم الحساب", "حساب المستفيد", "to account", "beneficiary account", "account number", "account no", "to")
        )

        // 9. Status
        val status = when {
            Regex("""ناجحة|تمت العملية|تم التحويل|successful|success|completed|approved""", RegexOption.IGNORE_CASE).containsMatchIn(norm) -> "ناجحة"
            Regex("""فاشلة|مرفوضة|failed|declined|rejected|error""", RegexOption.IGNORE_CASE).containsMatchIn(norm) -> "فاشلة"
            Regex("""معلقة|قيد التنفيذ|pending|processing""", RegexOption.IGNORE_CASE).containsMatchIn(norm) -> "معلقة"
            else -> "غير معروفة"
        }

        // 10. Names & Notes (smart Bankak column extraction: after "Success" line)
        var senderName = extractLabeledValue(lines, listOf("اسم المرسل", "sender name", "from name"))
        var recipientName = extractLabeledValue(lines, listOf("اسم المستلم", "المستفيد", "recipient name", "to account title", "beneficiary"))
        var notes = extractLabeledValue(lines, listOf("الملاحظات", "ملاحظات", "الوصف", "البيان", "comment", "notes", "note", "description", "remarks"))

        if (isLabelNoise(senderName)) senderName = ""
        if (isLabelNoise(recipientName)) recipientName = ""
        if (isLabelNoise(notes)) notes = ""

        val successIdx = lines.indexOfFirst {
            it.equals("success", true) || it.equals("successful", true) || it.contains("ناجحة")
        }
        if (successIdx >= 0) {
            val afterSuccess = lines.drop(successIdx + 1)
                .takeWhile { !isLabelLine(it) && !it.lowercase(Locale.ROOT).contains("print") && !it.lowercase(Locale.ROOT).contains("download") }
                .map { cleanNoise(it) }
                .filter { it.length >= 2 }

            if (recipientName.isEmpty() && afterSuccess.isNotEmpty()) {
                val candName = afterSuccess.firstOrNull { !isPureNoise(it) && it.any { ch -> ch.isLetter() } }
                if (candName != null) recipientName = candName
            }
            if (notes.isEmpty() && afterSuccess.size >= 2) {
                val nameUsed = recipientName
                val candNote = afterSuccess.firstOrNull { it != nameUsed && !isPureNoise(it) && it.any { ch -> ch in '\u0600'..'\u06FF' } }
                    ?: afterSuccess.getOrNull(1)
                if (candNote != null && !isPureNoise(candNote)) notes = candNote
            }
        }

        // 11. Confidence & Review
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

    private fun isLabelLine(s: String): Boolean {
        val l = s.trim().lowercase(Locale.ROOT)
        return l in listOf(
            "trx. id", "trx id", "date & time", "date", "trx. type", "trx type",
            "amount", "from", "to", "status", "to account title", "comment",
            "notes", "print", "download", "share"
        ) || l.startsWith("©") || l.contains("bank of khartoum")
    }

    private fun isLabelNoise(s: String): Boolean {
        return s.isBlank() || isLabelLine(s) || s.length <= 2
    }

    private fun isPureNoise(s: String): Boolean {
        val l = s.trim().lowercase(Locale.ROOT)
        return l in listOf("daw", "drop", "tet", "oe", "print", "download", "share") || l.length < 3
    }

    private fun cleanNoise(s: String): String {
        return s
            .replace(Regex("""^[\s\-•·*0oO|]+(?=[A-Za-z\u0600-\u06FF])"""), "")
            .replace(Regex("""\s+(drop|daw|tet|print|download|share)\b.*$""", RegexOption.IGNORE_CASE), "")
            .trim()
    }

    private fun extractDate(norm: String): String {
        // e.g. 26-Dec-2026
        val alpha = Regex("""\b(\d{1,2})[-/\s]([A-Za-z]{3})[A-Za-z]*[-/\s](\d{4})\b""").find(norm)
        if (alpha != null) {
            val d = alpha.groupValues[1].padStart(2, '0')
            val m = monthMap[alpha.groupValues[2].lowercase(Locale.ROOT)] ?: "01"
            val y = alpha.groupValues[3]
            return "$y-$m-$d"
        }
        val num = Regex("""(\d{4}[-/]\d{1,2}[-/]\d{1,2})|(\d{1,2}[-/]\d{1,2}[-/]\d{4})""").find(norm)
        if (num != null) return normalizeDate(num.value)
        return ""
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
                    if (after.isNotEmpty() && !isLabelLine(after)) return after
                    if (i + 1 < lines.size && !isLabelLine(lines[i + 1])) return lines[i + 1].trim()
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
