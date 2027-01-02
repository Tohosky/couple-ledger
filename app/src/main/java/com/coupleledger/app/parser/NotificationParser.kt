package com.coupleledger.app.parser

import com.coupleledger.app.BuildConfig

data class ParsedTx(
    val ok: Boolean,
    val txType: String = "지출",
    val amount: Long = 0L,
    val merchant: String = "",
    val isCancel: Boolean = false,
    val reason: String = "",
    val isBankWithdrawal: Boolean = false
)

data class ParsedBrokerageEvent(
    val ok: Boolean,
    val eventType: String = "", // "매수", "매도", "분배금"
    val brokerage: String = "",
    val accountHint: String = "",
    val tickerOrName: String = "",
    val quantity: Double = 0.0,
    val unitPrice: Double = 0.0,
    val currency: String = "KRW",
    val amountNative: Double = 0.0
)

object NotificationParser {

    private val FINANCE_PKG_REGEX = Regex(
        ".*(kb|shinhan|shcard|woori|hana|hyundai|ehyundai|smcard|samsungcard|lotte|lcac|kakaobank|toss|kakaopay|naver|nh|nonghyup|ibk|epost|kfcc|kbank|incheon|incheoneum|eumcard|kona|konai|localpay|gyeonggi|zeropay).*",
        RegexOption.IGNORE_CASE
    )
    private val MSG_PKG_REGEX = Regex(".*(messaging|kakao\\.talk).*", RegexOption.IGNORE_CASE)
    private val MSG_KEYWORD_REGEX = Regex("(?s).*(승인|결제|출금|입금|취소|이체|카드).*")
    private val PAY_DUP_CARD_REGEX = Regex("(?s).*(?:(?:신한|국민|KB|현대|삼성|롯데|우리|하나|BC|농협)\\s*(?:카드|체크|신용)|체크카드|신용카드).*")

    private val HARD_NOISE_KEYWORDS = listOf(
        "청구서", "결제예정", "결제 예정", "인증번호",
        "광고", "(광고)", "프로모션", "출석체크", "당첨",
        "명세서", "한도상향", "대출안내", "대출상담", "대출한도", "대출광고", "대출모집",
        "금리안내", "만기안내",
        "로그인", "보안코드", "OTP", "자동이체예정", "자동이체 예정", "출금예정", "출금 예정", "포인트적립안내",
        "결제 혜택", "보너스 포인트 적립", "포인트 적립", "머니 적립",
        "한번 더 뽑기", "한 번 더 뽑기", "포인트 뽑기", "포인트뽑기", "목표환율", "목표가 도달",
        "분배금 입금 안내", "앱이 실행중", "실행중입니다",
        "세뱃돈(흰봉투)", "흰봉투", "혜택 받기"
    )
    private val SOFT_NOISE_KEYWORDS = listOf("이벤트", "쿠폰", "혜택")

    private val BUILTIN_MERCHANT_ALIASES = listOf(
        "주식회사비케이알" to "버거킹",
        "비케이알" to "버거킹",
        "한국맥도날드" to "맥도날드",
        "에스씨케이컴퍼니" to "스타벅스",
        "스타벅스커피코리아" to "스타벅스",
        "우아한형제들" to "배달의민족",
        "위대한상상" to "요기요",
        "주식회사아성다이소" to "다이소",
        "아성다이소" to "다이소",
        "지에스(gs)25" to "GS25",
        "지에스25" to "GS25",
        "비지에프리테일" to "CU",
        "코리아세븐" to "세븐일레븐",
        "씨제이올리브영" to "올리브영",
        "이마트에브리데이" to "이마트",
        "에스케이텔레콤" to "SK텔레콤",
        "엘지유플러스" to "LG유플러스",
        "엘지전자" to "LG전자",
        "에프알엘코리아" to "유니클로",
        "컬리페이" to "컬리",
        "쿠팡(쿠페이)" to "쿠팡",
        "쿠페이" to "쿠팡",
        "쿠팡주식회사" to "쿠팡",
        "쿠팡이츠서비스" to "쿠팡이츠",
        "코스트코코리아" to "코스트코",
        "메가엠지씨" to "메가커피",
        "카카오모빌리티" to "카카오T",
        "한국철도공사" to "코레일",
        "에스알" to "SRT",
        "에스에스지닷컴" to "SSG닷컴",
        "지마켓글로벌" to "지마켓",
        "십일번가" to "11번가",
        "무신사페이먼츠" to "무신사",
        "구글페이먼트" to "구글플레이",
        "넷플릭스서비시스" to "넷플릭스"
    )

    private val OPAQUE_PG_KEYWORDS = listOf(
        "인터넷상거래", "kg이니시스", "이니시스", "나이스페이", "나이스정보",
        "nhnkcp", "kcp", "한국사이버결제", "nhn한국사이버결제", "엔에이치엔한국사이버결제",
        "토스페이먼츠", "토스페이_컨텐츠", "토스페이컨텐츠",
        "네이버파이낸셜", "naverfinancial",
        "다날", "페이레터", "네이버페이", "카카오페이", "페이코", "삼성페이",
        "애플페이", "스마트로", "올앳", "모빌리언스", "헥토파이낸셜", "세틀뱅크",
        "스마일페이", "엘페이", "페이북", "미확인가맹점", "일시불", "할부"
    )

    fun isOpaquePgMerchant(merchant: String): Boolean {
        val norm = stripInvisibleChars(merchant).trim().lowercase().replace(Regex("\\s+"), "")
        if (norm.isEmpty()) return true
        return OPAQUE_PG_KEYWORDS.any { norm == it || (it.length >= 4 && norm.contains(it)) }
    }

    /**
     * Extracts 1-tap exclusion candidate tokens from raw notification title/body
     * (customer name, card+4 digits, masked account prefix, (4-digit) suffix, named accounts).
     */
    fun extractExcludeCandidates(title: String, body: String): List<String> {
        val sTitle = stripInvisibleChars(title).trim()
        val sBody = stripInvisibleChars(body).trim()
        val full = "$sTitle $sBody"
        val out = linkedSetOf<String>()

        // 1. Customer name pattern (e.g. 고객명 가족명님 -> 가족명)
        Regex("고객명\\s*([가-힣*]{2,5})님?").findAll(full).forEach {
            val v = it.groupValues[1].trim().removeSuffix("님")
            if (v.length >= 2) out.add(v)
        }
        // 2. Card name + 4 digits (e.g. KB국민카드1234)
        Regex("([가-힣A-Za-z]+카드\\d{4})").findAll(full).forEach {
            out.add(it.groupValues[1].trim())
        }
        // 3. Bank masked account prefix (e.g. 1002-000-000, 657-00-0)
        Regex("(\\d{3,4}-\\d{2,4}-\\d{1,4})").findAll(full).forEach {
            val v = it.groupValues[1].trim()
            if (!Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(v)) out.add(v)
        }
        // 4. Parenthesized 4-digit account/card suffix (e.g. (6649), (8478), (3335))
        Regex("(\\(\\d{4}\\))").findAll(full).forEach {
            out.add(it.groupValues[1])
        }
        // 5. Named account tokens
        listOf("모임통장", "서브통장", "세이프박스", "비상금통장").forEach { tok ->
            if (full.contains(tok)) out.add(tok)
        }
        // 6. Non-generic title as fallback
        if (sTitle.length in 2..20 &&
            !Regex("^(승인|승인내역|승인취소|결제|출금|입금|알림|카드|은행|페이)").containsMatchIn(sTitle) &&
            !Regex("\\d+원").containsMatchIn(sTitle)
        ) {
            out.add(sTitle)
        }
        return out.toList().take(6)
    }

    private val COUPLE_NAMES: List<String> by lazy {
        BuildConfig.COUPLE_NAMES.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    }
    private val SELF_ACCOUNT_WORDS = listOf("세이프박스", "내토스뱅크", "내계좌", "모임통장", "서브통장", "비상금통장", "저금통")

    /**
     * Strips invisible Unicode bidi/isolate/zero-width markers (e.g. \u2068KB국민카드\u2069, \u200E네이버페이)
     * so excluded keywords, payment method matching, and category rules never silently miss.
     */
    fun stripInvisibleChars(s: String): String =
        s.replace(Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u206F\\uFEFF]"), "")

    private val PACKAGE_DISPLAY_NAMES = mapOf(
        "com.kbstar.kbbank" to "국민은행",
        "com.kbcard.cxh.appcard" to "국민카드",
        "com.shinhan.sbanking" to "신한은행",
        "com.shinhan.o2o" to "신한은행",
        "com.shcard.smartpay" to "신한카드",
        "com.wooribank.smart.npib" to "우리은행",
        "com.wooricard.smartapp" to "우리카드",
        "com.kebhana.hanapush" to "하나은행",
        "com.hanabank.oqf" to "하나은행",
        "com.hanaskcard.rocomo.potal" to "하나카드",
        "com.hanaskcard.paycla" to "하나카드",
        "com.hyundaicard.appcard" to "현대카드",
        "com.ehyundai.mcard" to "현대카드",
        "kr.co.samsungcard.mpocket" to "삼성카드",
        "com.lcacApp" to "롯데카드",
        "com.lottemembers.android" to "롯데카드",
        "com.kakaobank.channel" to "카카오뱅크",
        "viva.republica.toss" to "토스뱅크",
        "com.kakaopay.app" to "카카오페이",
        "com.nhnent.payapp" to "페이코",
        "com.naverfin.payapp" to "네이버페이",
        "com.nhn.android.search" to "네이버페이",
        "nh.smart.banking" to "농협은행",
        "com.ibk.android.ionebank" to "기업은행",
        "com.kbankwith.smartbank" to "케이뱅크",
        "com.samsung.android.messaging" to "문자메시지",
        "com.google.android.apps.messaging" to "문자메시지",
        "com.kakao.talk" to "카카오톡",
        "gov.incheon.incheoneum" to "이음카드",
        "kr.or.incheoneum" to "이음카드",
        "com.konai.incheoneum" to "이음카드",
        "com.konai.konacard" to "이음카드",
        "com.konai.kona" to "이음카드",
        "com.konai.localpay" to "이음카드"
    )

    val DISPLAY_SHEET_ALIASES = mapOf(
        "신한은행" to "신한sol뱅크",
        "국민은행" to "kb스타뱅킹",
        "우리은행" to "우리won뱅킹",
        "하나은행" to "하나원큐",
        "신한카드" to "신한sol페이",
        "하나카드" to "하나페이"
    )

    /**
     * Aggregator/proxy apps that relay another card's transaction in their notification body
     * (e.g., Toss MyData real-time notification for Lotte Card small purchases < 50,000 KRW).
     */
    fun isProxyNotificationApp(pkg: String): Boolean {
        val pLow = pkg.lowercase()
        return pLow.contains("toss") ||
            pLow.contains("messaging") ||
            pLow.contains("kakao.talk") ||
            pLow.contains("kakaopay") ||
            pLow.contains("naverfin") ||
            pLow.contains("nhn.android.search")
    }

    private val BROKERAGE_PKG_REGEX = Regex(
        ".*(meritz|imeritz|truefriend|koreainvest|kbsec|mable|nhsec|namuh|miraeasset|shinhaninvest|alpha|samsungpop|mpop|kiwoom|hero|hanasec|toss|dunamu|upbit|bithumb).*?",
        RegexOption.IGNORE_CASE
    )
    private val BROKERAGE_EVENT_REGEX = Regex("(?s).*(매수\\s*체결|매도\\s*체결|자동매수\\s*체결|자동매도\\s*체결|매수\\s*완료|매도\\s*완료|구매\\s*완료|판매\\s*완료|체결\\s*안내|체결\\s*완료|체결수량|체결단가|주식\\s*매수|주식\\s*매도|분배금\\s*입금|배당금\\s*입금|분배금\\s*지급|배당금\\s*지급|배당금이\\s*들어왔|분배금이\\s*들어왔|해외주식\\s*분배금|현금배당|국내주식\\s*매수|국내주식\\s*매도|해외주식\\s*매수|해외주식\\s*매도|주문\\s*체결).*")
    private val BROKERAGE_NON_EXEC_REGEX = Regex("(?s).*(미체결\\s*안내|주문\\s*접수|주문\\s*취소|정정\\s*주문|취소\\s*수량|앱이\\s*실행중).*")

    private val BROKERAGE_NAME_MAP = listOf(
        "메리츠" to "메리츠증권",
        "한국투자" to "한국투자증권",
        "한투" to "한국투자증권",
        "하나증권" to "하나증권",
        "원큐프로" to "하나증권",
        "KB증권" to "KB증권",
        "M-able" to "KB증권",
        "NH투자" to "NH투자증권",
        "나무" to "NH투자증권",
        "미래에셋" to "미래에셋증권",
        "신한투자" to "신한투자증권",
        "신한알파" to "신한투자증권",
        "삼성증권" to "삼성증권",
        "키움" to "키움증권",
        "토스증권" to "토스증권",
        "업비트" to "업비트",
        "빗썸" to "빗썸"
    )

    private val POS_FILL_QTY_REGEX = Regex("(?:(?<!미)체결수량\\s*[:：]?\\s*(?:[1-9]|0+\\.\\d*[1-9])|(?<![\\d.])(?:[1-9]\\d*|0+\\.\\d*[1-9]\\d*)\\s*(?:주|개)\\s*(?:매수|매도|자동매수|자동매도)?\\s*체결)")

    fun isBrokerageNotification(pkg: String, title: String, msg: String): Boolean {
        val combined = "$title $msg"
        if (BROKERAGE_NON_EXEC_REGEX.containsMatchIn(combined)) return false
        if (!BROKERAGE_EVENT_REGEX.containsMatchIn(combined)) return false
        if (combined.contains("(광고)") || combined.contains("이벤트") || combined.contains("쿠폰")) return false
        val hasPosFill = POS_FILL_QTY_REGEX.containsMatchIn(combined)
        // Reject unfilled notices (e.g. "미체결", "체결안됨") unless an explicit positive fill qty is also present (partial fill)
        if (Regex("(미체결|체결\\s*안됨|체결\\s*불가|체결\\s*취소)").containsMatchIn(combined) && !hasPosFill) return false
        // Reject explicit 0-share fill messages such as "체결수량 : 0주" or "0주 매도체결"
        if (Regex("(?<!미)체결수량\\s*[:：]?\\s*0+(?:\\.0+)?\\s*(?:주|개)?").containsMatchIn(combined) && !hasPosFill) return false
        if (Regex("(?<!\\d)0+(?:\\.0+)?\\s*(?:주|개)\\s*(?:매수|매도)?\\s*체결").containsMatchIn(combined) && !hasPosFill) return false
        val pLow = pkg.lowercase()
        val isBrokerageApp = BROKERAGE_PKG_REGEX.matches(pLow) || pLow.contains("messaging") || pLow.contains("kakao.talk")
        val hasBrokerageWord = Regex("(증권|나무|mPOP|M-able|알파|원큐프로|체결|자동매수체결|자동매도체결|매수\\s*완료|매도\\s*완료|구매\\s*완료|판매\\s*완료|분배금|배당금|현금배당|토스증권|계좌번호|업비트|빗썸|가상자산|코인|원화마켓)", RegexOption.IGNORE_CASE).containsMatchIn(combined)
        return isBrokerageApp && hasBrokerageWord
    }

    fun parseBrokerageNotification(pkg: String, title: String, body: String): ParsedBrokerageEvent {
        val full = "$title\n$body".trim()
        if (!isBrokerageNotification(pkg, title, body)) return ParsedBrokerageEvent(ok = false)

        val brokerage = BROKERAGE_NAME_MAP.firstOrNull { (k, _) ->
            full.contains(k, ignoreCase = true) || pkg.contains(k, ignoreCase = true)
        }?.second ?: when {
            pkg.contains("meritz", true) -> "메리츠증권"
            pkg.contains("truefriend", true) -> "한국투자증권"
            pkg.contains("hanasec", true) -> "하나증권"
            pkg.contains("kbsec", true) -> "KB증권"
            pkg.contains("miraeasset", true) -> "미래에셋증권"
            pkg.contains("samsungpop", true) -> "삼성증권"
            pkg.contains("kiwoom", true) -> "키움증권"
            pkg.contains("dunamu", true) || pkg.contains("upbit", true) -> "업비트"
            pkg.contains("bithumb", true) -> "빗썸"
            else -> ""
        }

        val eventType = when {
            Regex("(분배금|배당금|현금배당|배당\\s*입금|배당금이|분배금이)").containsMatchIn(full) -> "분배금"
            Regex("(매도|판매)").containsMatchIn(full) -> "매도"
            Regex("(매수|구매)").containsMatchIn(full) -> "매수"
            else -> return ParsedBrokerageEvent(ok = false)
        }

        // Dedicated slash-separated parser for Korea Investment auto-buy SMS:
        // "(한국투자)김영희님/SOL 미국나스닥100/     2주/    15,585원/자동매수체결 되었습니다."
        val kisLine = body.replace("\r", "").lines().firstOrNull {
            (it.contains("(한국투자)") || it.contains("자동매수체결") || it.contains("자동매도체결")) && it.contains("/")
        }
        if (kisLine != null) {
            val segs = kisLine.split("/").map { it.trim() }.filter { it.isNotEmpty() }
            if (segs.size >= 4) {
                val stockName = segs[1].take(40)
                val kQty = Regex("([\\d,]+(?:\\.\\d+)?)").find(segs[2])?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull() ?: 0.0
                val kUsd = segs[3].contains("$") || segs[3].contains("USD", ignoreCase = true)
                val kPrice = Regex("([\\d,]+(?:\\.\\d+)?)").find(segs[3])?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull() ?: 0.0
                if (stockName.isNotEmpty() && kQty > 0.0) {
                    return ParsedBrokerageEvent(
                        ok = true,
                        eventType = eventType,
                        brokerage = brokerage.ifEmpty { "한국투자증권" },
                        accountHint = "",
                        tickerOrName = stockName,
                        quantity = kQty,
                        unitPrice = kPrice,
                        currency = if (kUsd) "USD" else "KRW",
                        amountNative = if (kPrice > 0.0) kQty * kPrice else 0.0
                    )
                }
            }
        }

        val accountHint = Regex("계좌(?:번호)?\\s*[:：]?\\s*([\\d*\\-]{4,20})").find(full)?.groupValues?.get(1)?.trim().orEmpty()
        val isUsd = Regex("(?:\\bUSD\\s*[\\d,]|\\$\\s*[\\d,]|[\\d,]+(?:\\.\\d+)?\\s*(?:USD|달러)|세후(?:금액|배당)?\\s*[:：]?\\s*(?:USD|\\$)|(?:체결단가|체결가격|단가|1주당|주당)\\s*[:：]?\\s*(?:USD|\\$))", RegexOption.IGNORE_CASE).containsMatchIn(full)
            || (!Regex("[\\d,]+\\s*원").containsMatchIn(full) && Regex("\\bUSD\\b", RegexOption.IGNORE_CASE).containsMatchIn(full))
        val currency = if (isUsd) "USD" else "KRW"

        // Ticker / stock / coin name extraction (e.g. "종목명 : ISHARES 20+Y TREASURY BOND (TLT)", "(0091C0)", "비트코인(BTC)")
        val labelName = Regex("(?:종목명?|종목|코인)\\s*[:：]\\s*([^\\n\\r]+)").find(full)?.groupValues?.get(1)?.trim().orEmpty()
        val tickerFromParen = Regex("\\(([A-Z]{1,6}(?:\\.[A-Z]{1,2})?|[0-9][0-9A-Z]{5})\\)")
            .findAll(labelName.ifEmpty { full })
            .map { it.groupValues[1] }
            .lastOrNull()
            .orEmpty()
        val knownCoinName = Regex("(비트코인|이더리움|솔라나|리플|도지코인|테더)").find(full)?.groupValues?.get(1).orEmpty()
        val meritzPushName = Regex("\\d{1,2}:\\d{2}\\s+(.+?)\\s+[\\d,]+(?:\\.\\d+)?\\s*(?:주|개)").find(full)?.groupValues?.get(1)?.trim().orEmpty()
        val tickerOrName = when {
            tickerFromParen.isNotEmpty() -> tickerFromParen
            labelName.isNotEmpty() -> labelName.replace(Regex("\\s+"), " ").take(40)
            knownCoinName.isNotEmpty() -> knownCoinName
            meritzPushName.isNotEmpty() -> meritzPushName.replace(Regex("\\s+"), " ").take(40)
            else -> Regex("(?:매수|매도)\\s*(?:체결)?\\s*[:：]?\\s*([가-힣A-Za-z0-9&+\\- ]{2,28})\\s+\\d").find(full)?.groupValues?.get(1)?.trim().orEmpty()
                .ifEmpty { "확인 필요 종목" }
        }

        if (eventType == "분배금") {
            val usdAmt = Regex("세후(?:금액|배당)?\\s*[:：]?\\s*(?:USD|\\$)\\s*([\\d,]+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE).find(full)?.groupValues?.get(1)
                ?: Regex("세후(?:금액|배당)?\\s*[:：]?\\s*([\\d,]+(?:\\.\\d+)?)\\s*(?:USD|달러)", RegexOption.IGNORE_CASE).find(full)?.groupValues?.get(1)
                ?: Regex("(?:USD|\\$)\\s*([\\d,]+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE).find(full)?.groupValues?.get(1)
                ?: Regex("([\\d,]+(?:\\.\\d+)?)\\s*(?:USD|달러)", RegexOption.IGNORE_CASE).find(full)?.groupValues?.get(1)
            val krwAmt = Regex("세후(?:금액|배당)?\\s*[:：]?\\s*(?:KRW|원화)?\\s*([\\d,]+)\\s*원?").find(full)?.groupValues?.get(1)
                ?: Regex("([\\d,]+)\\s*원").find(full)?.groupValues?.get(1)
            val amt = if (isUsd) {
                usdAmt?.replace(",", "")?.toDoubleOrNull() ?: 0.0
            } else {
                krwAmt?.replace(",", "")?.toDoubleOrNull() ?: 0.0
            }
            if (amt <= 0.0) return ParsedBrokerageEvent(ok = false)
            return ParsedBrokerageEvent(
                ok = true, eventType = eventType, brokerage = brokerage, accountHint = accountHint,
                tickerOrName = tickerOrName, currency = currency, amountNative = amt
            )
        }

        // Buy / Sell fill extraction: prefer explicit 체결수량 and accept both 주 and 개 units
        val nonFillStripped = full
            .replace(Regex("(?:주문|미체결|취소|정정|잔여)\\s*수량\\s*[:：]?\\s*[\\d,]+(?:\\.\\d+)?\\s*(?:주|개)?"), " ")
            .replace(Regex("[\\d,]+(?:\\.\\d+)?\\s*(?:주|개)\\s*미체결"), " ")
        val qty = (Regex("(?<!미)체결수량\\s*[:：]?\\s*([\\d,]+(?:\\.\\d+)?)").find(full)?.groupValues?.get(1)
            ?: Regex("(?<![주문미체결취소정정잔여])(?:수량)\\s*[:：]?\\s*([\\d,]+(?:\\.\\d+)?)").find(nonFillStripped)?.groupValues?.get(1)
            ?: Regex("([\\d,]+(?:\\.\\d+)?)\\s*(?:주|개)\\s*(?:매수|매도|자동매수|자동매도)?\\s*체결").find(nonFillStripped)?.groupValues?.get(1)
            ?: Regex("([\\d,]+(?:\\.\\d+)?)\\s*(?:주|개)").find(nonFillStripped)?.groupValues?.get(1))
            ?.replace(",", "")?.toDoubleOrNull() ?: 0.0

        val hasExplicitUnitPrice = Regex("(?:체결단가|체결가격|단가|1주당|주당)").containsMatchIn(full)
        val rawFallbackAmt = if (isUsd) {
            (Regex("(?:USD|\\$)\\s*([\\d,]+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE).find(full)?.groupValues?.get(1)
                ?: Regex("([\\d,]+(?:\\.\\d+)?)\\s*(?:USD|달러)", RegexOption.IGNORE_CASE).find(full)?.groupValues?.get(1))
                ?.replace(",", "")?.toDoubleOrNull() ?: 0.0
        } else {
            Regex("([\\d,]+)\\s*원").find(full)?.groupValues?.get(1)
                ?.replace(",", "")?.toDoubleOrNull() ?: 0.0
        }
        val explicitUnitPrice = if (isUsd) {
            Regex("(?:체결단가|체결가격|단가|1주당|주당)\\s*[:：]?\\s*(?:USD|\\$)?\\s*([\\d,]+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE).find(full)?.groupValues?.get(1)
                ?.replace(",", "")?.toDoubleOrNull() ?: 0.0
        } else {
            Regex("(?:체결단가|체결가격|단가|1주당|주당)\\s*[:：]?\\s*([\\d,]+(?:\\.\\d+)?)\\s*원?").find(full)?.groupValues?.get(1)
                ?.replace(",", "")?.toDoubleOrNull() ?: 0.0
        }

        // Never treat 0-share / unfilled orders as buy/sell executions
        if (qty <= 0.0) return ParsedBrokerageEvent(ok = false)
        // When no explicit unit price keyword is present, treat the stated amount as the TOTAL execution amount
        // so "10주 550,000원" / "100개 350,000원" / "2주 80,000원" never multiply total * qty!
        val isTotalFallback = !hasExplicitUnitPrice && explicitUnitPrice <= 0.0 && rawFallbackAmt > 0.0
        val unitPrice = when {
            explicitUnitPrice > 0.0 -> explicitUnitPrice
            isTotalFallback -> rawFallbackAmt / qty
            else -> rawFallbackAmt
        }
        val totalAmt = when {
            isTotalFallback -> rawFallbackAmt
            unitPrice > 0.0 -> qty * unitPrice
            else -> 0.0
        }
        return ParsedBrokerageEvent(
            ok = true, eventType = eventType, brokerage = brokerage, accountHint = accountHint,
            tickerOrName = tickerOrName, quantity = qty, unitPrice = unitPrice,
            currency = currency, amountNative = totalAmt
        )
    }

    fun shouldProcessNotification(pkg: String, title: String, msg: String): Boolean {
        if (pkg.isBlank() || (title.isBlank() && msg.isBlank())) return false
        if (isBrokerageNotification(pkg, title, msg)) return true
        if (!title.contains("원") && !msg.contains("원")) return false
        val pLow = pkg.lowercase()
        if (pLow.contains("spay") || pLow.contains("samsungpay")) return false

        // Skip pure point/cashback reward notifications (e.g., Toss "577원 적립 / 페이스페이 결제 혜택")
        if (title.contains("적립") && !title.contains("결제") && !title.contains("출금") && !title.contains("승인") && !title.contains("입금")) {
            return false
        }

        val isFinanceApp = FINANCE_PKG_REGEX.matches(pLow)
        val isFinanceMsg = MSG_PKG_REGEX.matches(pLow) && (MSG_KEYWORD_REGEX.matches(msg) || MSG_KEYWORD_REGEX.matches(title))
        if (!isFinanceApp && !isFinanceMsg) return false

        if (pLow.contains("kakaopay") || pLow.contains("naver")) {
            if (PAY_DUP_CARD_REGEX.matches(msg) || PAY_DUP_CARD_REGEX.matches(title)) {
                return false
            }
        }
        return true
    }

    fun isNoiseNotification(app: String, title: String, body: String): Boolean {
        val rawCombined = stripInvisibleChars("$app $title $body").trim()
        if (rawCombined.isEmpty()) return true
        // Strip Toss footer "보너스 포인트 적립 가능" BEFORE noise check so real card approvals
        // (e.g. "모두의주차장", "삼성전자(주)") are NOT falsely dropped by "포인트 적립"!
        val combined = rawCombined.replace(Regex("보너스\\s*포인트\\s*적립\\s*가능"), " ")
        val cTitle = stripInvisibleChars(title)
        if (cTitle.contains("적립") && !cTitle.contains("결제") && !cTitle.contains("승인") && !cTitle.contains("출금") && !cTitle.contains("입금")) return true
        // Skip 1-won account ownership verification micro-deposits (e.g. "입금 1원 ... 오픈뱅킹입금 1")
        if (Regex("(?:^|\\s)1\\s*원(?:\\s|$)").containsMatchIn(combined) &&
            Regex("(오픈뱅킹|계좌확인|인증|전자금융)").containsMatchIn(combined)
        ) return true
        // Block point-draw rewards (e.g. "[현장결제] 롯데카드X삼성페이 한번 더 뽑기 포인트 124원이 적립되었어요.")
        if (Regex("포인트\\s*[\\d,]+\\s*원이?\\s*적립").containsMatchIn(combined)) return true
        // Block Toss/brokerage stock price move alerts (e.g. "올릭스 📈 주식 가격이 5% 올랐어요(112,000원)")
        if (Regex("(?:주식\\s*가격이|주가가|시세가|목표가|지정가).*(?:올랐어요|내렸어요|도달|상승|하락)").containsMatchIn(combined)) return true
        // Block scheduled auto-transfer / upcoming withdrawal notices (e.g. "자동이체 예정안내 / 총 20,000원이 출금될 예정이에요")
        if (Regex("(?:자동이체|출금|결제|이체)\\s*(?:될\\s*)?예정").containsMatchIn(combined)) return true
        // Block payment request prompts before actual completion (e.g. "네이버페이로 16,000원을 결제해주세요.")
        if (Regex("결제\\s*해\\s*주세요").containsMatchIn(combined)) return true
        // Block KakaoBank micro-event rewards (e.g. "세뱃돈(흰봉투) → 입출금통장 19원") without blocking real family gifts
        if (Regex("세뱃돈\\s*\\([^)]*봉투\\)").containsMatchIn(combined)) return true
        // Block merchant/shopping-mall/subscription order & billing KakaoTalk/SMS confirmations (with or without colons)
        val appLow = app.lowercase()
        if ((appLow.contains("kakao.talk") || appLow.contains("messaging")) &&
            Regex("주문번호\\s*[:：▶·]?|주문이\\s*(?:정상적으로\\s*)?(?:접수|완료)|결제\\s*(?:수단|방법)\\s*[:：▶·\\n]|▶\\s*(?:상품명|제품명|결제\\s*금액|결제\\s*방법|결제\\s*수단|주문번호)|(?:제품명|상품명)\\s*[:：▶·\\n]|정기결제\\s*완료\\s*안내|구독\\s*중인\\s*상품|새로운\\s*구독\\s*기간").containsMatchIn(combined)
        ) return true
        if (HARD_NOISE_KEYWORDS.any { combined.contains(it) }) return true
        val looksLikeRealTx = Regex("(?:승인|결제완료|결제\\s*완료|결제되었습니다|일시불|할부|체크승인|신용승인|출금|입금)").containsMatchIn(combined)
        if (!looksLikeRealTx && SOFT_NOISE_KEYWORDS.any { combined.contains(it) }) return true
        return false
    }

    fun normalizeAppDisplayName(app: String): String {
        val raw = app.trim()
        if (raw.isEmpty()) return ""
        PACKAGE_DISPLAY_NAMES[raw]?.let { return it }
        val lower = raw.lowercase()
        PACKAGE_DISPLAY_NAMES[lower]?.let { return it }
        if (lower.contains('.')) {
            if (lower.contains("shinhan") || lower.contains("shcard")) return if (lower.contains("card") || lower.contains("pay")) "신한카드" else "신한은행"
            if (lower.contains("kbstar") || lower.contains("kbcard")) return if (lower.contains("card")) "국민카드" else "국민은행"
            if (lower.contains("woori")) return if (lower.contains("card")) "우리카드" else "우리은행"
            if (lower.contains("hana")) return if (lower.contains("card") || lower.contains("pay")) "하나카드" else "하나은행"
            if (lower.contains("hyundai")) return "현대카드"
            if (lower.contains("samsungcard") || lower.contains("smcard")) return "삼성카드"
            if (lower.contains("lotte") || lower.contains("lcac")) return "롯데카드"
            if (lower.contains("kakaobank")) return "카카오뱅크"
            if (lower.contains("kakaopay")) return "카카오페이"
            if (lower.contains("toss")) return "토스뱅크"
            if (lower.contains("naver")) return "네이버페이"
            if (lower.contains("nonghyup") || lower.contains("nh.")) return "농협은행"
            if (lower.contains("ibk")) return "기업은행"
            if (lower.contains("kbank")) return "케이뱅크"
            if (lower.contains("incheon") || lower.contains("eumcard") || lower.contains("kona")) return "이음카드"
        }
        return raw
    }

    fun applyBuiltinMerchantAlias(merchant: String): String {
        val trimmed = merchant.trim()
        val lowCompact = trimmed.lowercase().replace(Regex("\\s+"), "")
        for ((needle, alias) in BUILTIN_MERCHANT_ALIASES) {
            val nLow = needle.lowercase().replace(Regex("\\s+"), "")
            if (lowCompact.contains(nLow)) {
                // Keep store branch suffix when present (e.g. "지에스(GS)25 여의도" -> "GS25 여의도")
                if (alias == "GS25") {
                    val rest = trimmed
                        .replace(Regex("지에스\\s*\\(?GS\\)?\\s*25|지에스리테일", RegexOption.IGNORE_CASE), "")
                        .trim()
                    return if (rest.isNotEmpty()) "GS25 $rest" else "GS25"
                }
                return alias
            }
        }
        return trimmed
    }

    /**
     * Extracts bank SMS approval timestamp (e.g. "12/25 09:52" -> "12/25_09:52") to catch
     * delayed duplicate SMS deliveries hours later without affecting distinct same-amount purchases.
     */
    fun extractApprovalStamp(title: String, body: String): String {
        val full = "$title $body"
        val dt = Regex("(?:승인시각|결제시각|거래일시)?\\s*(\\d{1,2})[/.-](\\d{1,2})\\s+(\\d{1,2}:\\d{2})").find(full)
        if (dt != null) {
            val mm = dt.groupValues[1].padStart(2, '0')
            val dd = dt.groupValues[2].padStart(2, '0')
            val hm = dt.groupValues[3]
            return "$mm/$dd $hm"
        }
        return ""
    }

    fun isInternalTransfer(title: String, body: String, txTypeHint: String = ""): Boolean {
        val full = "$title $body".replace("\r", " ").replace("\n", " ")
        val compact = full.lowercase().replace(Regex("\\s+"), "")
        // Never treat real card approvals/purchases as transfers
        if (Regex("(카드결제|체크카드|신용카드|일시불|할부|승인취소|결제취소|매입취소|부분취소|환불)").containsMatchIn(compact)) {
            return false
        }
        // Interest notifications are income (배당·이자), never transfers
        if (Regex("(정기이자|예금이자|이자받는날)").containsMatchIn(compact)) return false
        // Card bill settlement is always an internal transfer
        if (compact.contains("카드대금")) return true
        // Bank withdrawals recharging prepaid local/pay cards (e.g. Woori "[출금] 인천이음카드 30,000원")
        // Never treat actual Eum Card app purchases as transfers!
        if (!Regex("(결제|승인)").containsMatchIn(compact) &&
            Regex("(\\[출금\\]|출금)").containsMatchIn(compact) &&
            Regex("(인천이음카드|인천이음|이음카드|코나카드|카카오페이|토스페이|네이버페이)").containsMatchIn(compact)
        ) return true
        if (SELF_ACCOUNT_WORDS.any { compact.contains(it) }) return true
        if (full.contains("→")) {
            val left = full.substringBefore("→").lowercase().replace(Regex("\\s+"), "")
            val right = full.substringAfter("→").lowercase().replace(Regex("\\s+"), "")
            val leftIsCouple = COUPLE_NAMES.any { left.contains(it.lowercase()) }
            val rightIsSelf = right.contains("입출금통장") || right.contains("내") || SELF_ACCOUNT_WORDS.any { right.contains(it) }
            val leftIsOwnAcc = left.contains("입출금통장") || SELF_ACCOUNT_WORDS.any { left.contains(it) }
            val rightIsWallet = Regex("(카카오페이|토스페이|네이버페이|페이코)").containsMatchIn(right)
            if (leftIsCouple && rightIsSelf) return true
            if (leftIsOwnAcc && (rightIsSelf || rightIsWallet)) return true
        }
        // Non-arrow bank deposit/withdrawal alerts with own or spouse name (e.g. Woori "[입금] 김희찬 1,000,000원 1002-000-000***계좌")
        // Exclude salary/bonus/dividend/refund deposits and account-holder greetings followed by "님".
        if (!Regex("(급여|월급|상여|보너스|배당|환급)").containsMatchIn(compact) &&
            (Regex("(입출금알림|\\[입금\\]|\\[출금\\]|전자금융입금|타행입금|오픈뱅킹입금)").containsMatchIn(compact) ||
                Regex("(입금|출금)").containsMatchIn(compact))
        ) {
            if (COUPLE_NAMES.any { name -> Regex("(?:^|\\[입금\\]|\\[출금\\]|\\s|원)[가-힣]?${Regex.escape(name)}(?!\\s*님)(?:\\s|\\d|\\(|계좌|$)").containsMatchIn(full) }) {
                return true
            }
        }
        return false
    }

    private fun isBankWithdrawalText(cleaned: String, isCancel: Boolean): Boolean {
        if (isCancel) return false
        if (Regex("(체크카드|체크승인|신용승인|일시불|할부|승인|결제)").containsMatchIn(cleaned) &&
            !Regex("(카드대금|자동이체\\s*안내)").containsMatchIn(cleaned)
        ) {
            return false
        }
        if (Regex("(카드대금|충전)").containsMatchIn(cleaned)) return false
        return Regex("(자동이체|오픈뱅킹출금|출금|송금|이체)").containsMatchIn(cleaned)
    }

    fun inferIncomeCategory(title: String, body: String, merchant: String): String {
        val hay = "$title $body $merchant".lowercase().replace(Regex("\\s+"), "")
        return when {
            Regex("(정기이자|이자받는날|이자|배당|분배금|캐시백|리워드|포인트)").containsMatchIn(hay) -> "배당·이자"
            Regex("(급여|월급|봉급|salary)").containsMatchIn(hay) -> "급여"
            Regex("(상여|보너스|성과급|인센티브)").containsMatchIn(hay) -> "상여·보너스"
            else -> "부수입·기타"
        }
    }

    fun isMerchantSimilar(m1: String, m2: String, strictExact: Boolean = false): Boolean {
        val k1 = normalizeMerchantKey(m1)
        val k2 = normalizeMerchantKey(m2)
        if (k1.isEmpty() || k2.isEmpty()) return false
        if (k1 == k2) return true
        if (!strictExact && k1.length >= 2 && k2.length >= 2 && (k1.contains(k2) || k2.contains(k1))) return true
        return false
    }

    fun normalizeMerchantKey(merchant: String): String {
        return merchant
            .replace(Regex("（[^）]*）"), " ")
            .replace(Regex("\\([^)]*\\)"), " ")
            .replace(Regex("\\[[^\\]]*\\]"), " ")
            .replace(Regex("주식회사|유한회사|㈜"), " ")
            .replace(Regex("\\d+"), " ")
            .replace(Regex("[^가-힣a-zA-Z\\s]"), " ")
            .replace(Regex("\\s+"), "")
            .trim()
            .lowercase()
    }

    fun parseNotification(app: String, title: String, body: String): ParsedTx {
        val sTitle = stripInvisibleChars(title)
        val sBody = stripInvisibleChars(body)
        val fullText = "$sTitle $sBody".replace(Regex("\\s+"), " ").trim()
        if (fullText.isEmpty()) return ParsedTx(ok = false, reason = "EMPTY_TEXT")

        val cleaned = fullText
            .replace(Regex("보너스\\s*포인트\\s*적립\\s*가능"), " ")
            .replace(Regex("(?:캐시백|적립금)\\s*[:：]?\\s*[\\d,]+\\s*원?"), " ")
            .replace(Regex("(?:거래후\\s*)?(?:계좌\\s*)?잔액\\s*[:：]?\\s*[\\d,]+\\s*원?"), " ")
            .replace(Regex("누적(?:이용|사용|결제)?(?:금액)?\\s*[:：]?\\s*[\\d,]+\\s*원?"), " ")
            .replace(Regex("(?:잔여|가용)(?:한도|포인트|머니)\\s*[:：]?\\s*[\\d,]+\\s*원?"), " ")
            .replace(Regex("입출금(?:통장|계좌)?"), "통장")

        var amount = extractAmount(cleaned)
        if (amount <= 0L) return ParsedTx(ok = false, reason = "NO_AMOUNT")

        val isCancel = Regex("(승인\\s*취소|결제\\s*취소|매입\\s*취소|부분\\s*취소|출금\\s*취소|환불|(?<!주문\\s?)취소(?!\\s*(?:수수료|위약금|안내|예정|요청|접수)))").containsMatchIn(cleaned)
        val internalTransfer = !isCancel && isInternalTransfer(sTitle, sBody)
        val bankWithdrawal = !internalTransfer && isBankWithdrawalText(cleaned, isCancel)
        val txType = when {
            internalTransfer -> "이체"
            bankWithdrawal -> "지출"
            else -> detectTxType(cleaned, isCancel)
        }
        if (isCancel && txType == "지출") {
            amount = -kotlin.math.abs(amount)
        }
        val rawMerchant = extractMerchant(fullText, cleaned, app, sTitle, sBody)
        val merchant = applyBuiltinMerchantAlias(rawMerchant)
        return ParsedTx(ok = true, txType = txType, amount = amount, merchant = merchant, isCancel = isCancel, isBankWithdrawal = bankWithdrawal)
    }

    private fun extractAmount(cleaned: String): Long {
        val verbAfter = Regex("(?:승인|결제|출금|입금|이체|송금|취소|환불)\\s*[:：]?\\s*([\\d,]+)\\s*원").find(cleaned)
        if (verbAfter != null) {
            val n = verbAfter.groupValues[1].replace(",", "").toLongOrNull() ?: 0L
            if (n > 0L) return n
        }
        val verbBefore = Regex("([\\d,]+)\\s*원\\s*(?:승인|결제|출금|입금|이체|송금|취소|환불|일시불|할부)").find(cleaned)
        if (verbBefore != null) {
            val n = verbBefore.groupValues[1].replace(",", "").toLongOrNull() ?: 0L
            if (n > 0L) return n
        }
        val wonMatch = Regex("([\\d,]+)\\s*원").find(cleaned)
        if (wonMatch != null) {
            val n = wonMatch.groupValues[1].replace(",", "").toLongOrNull() ?: 0L
            if (n > 0L) return n
        }
        return 0L
    }

    private fun detectTxType(cleaned: String, isCancel: Boolean): String {
        if (isCancel) return "지출"
        if (Regex("(체크카드|체크승인|신용승인|일시불|할부|승인|결제)").containsMatchIn(cleaned) &&
            !Regex("(카드대금|자동이체\\s*안내)").containsMatchIn(cleaned)
        ) {
            return "지출"
        }
        if (Regex("(카드대금|자동이체|오픈뱅킹|출금|이체|송금|충전)").containsMatchIn(cleaned)) {
            return "이체"
        }
        if (Regex("(입금|급여|월급|상여|이자|배당|캐시백|환급)").containsMatchIn(cleaned)) {
            return "수입"
        }
        return "지출"
    }

    private fun extractMerchant(fullText: String, cleanedText: String, app: String, title: String, body: String): String {
        val appLow = app.lowercase()
        val bodyLines = body.replace("\r", "").lines().map { it.trim() }.filter { it.isNotEmpty() }

        // 0. Regular interest messages (e.g. KakaoBank "오늘은 정기이자 받는 날!" / "정기 이자 → 세이프박스(8478)")
        if (Regex("(정기이자|정기\\s*이자|이자\\s*받는\\s*날)").containsMatchIn("$title $body")) {
            val bank = normalizeAppDisplayName(app).ifEmpty { "은행" }
            return "$bank 정기이자"
        }

        // 0.2 Self/couple non-arrow bank transfer (e.g. Woori "[입금] 홍길동 1,000,000원", "[출금] 인천이음카드 30,000원")
        if (!body.contains("→") && !Regex("(incheon|eumcard|kona)", RegexOption.IGNORE_CASE).containsMatchIn(appLow) && isInternalTransfer(title, body)) {
            if (Regex("(인천이음카드|인천이음|이음카드|코나카드)").containsMatchIn("$title $body")) {
                return "인천이음카드 충전"
            }
            val bank = normalizeAppDisplayName(app).ifEmpty { "은행" }
            val who = COUPLE_NAMES.firstOrNull { "$title $body".contains(it) }
            return if (who != null) "$bank 내 계좌 이동 ($who)" else "$bank 내 계좌 이동"
        }

        // 0.3 Incheon Eum / Kona local-pay card format
        if (Regex("(incheon|eumcard|kona|localpay)", RegexOption.IGNORE_CASE).containsMatchIn(appLow)) {
            val eumText = body.ifBlank { title }
            val label = Regex("(?:가맹점명?|사용처|결제처)\\s*[:：]\\s*([^\\n\\r()\\[\\]]+)").find(eumText)?.groupValues?.get(1)?.trim()
            if (!label.isNullOrBlank()) return cleanMerchantName(label)
            val inParen = Regex("(?:결제|승인)\\s*\\(([^()]{2,30})\\)").find(eumText)?.groupValues?.get(1)?.trim()
            if (!inParen.isNullOrBlank()) return cleanMerchantName(inParen)
            val fromAt = Regex("([^\\n]+?)에서\\s*[\\d,]+\\s*원").find(eumText)?.groupValues?.get(1)?.trim()
            if (!fromAt.isNullOrBlank()) return cleanMerchantName(fromAt)
        }

        // 0.5 KakaoBank arrow transfer format ("입출금통장(6649) → 카카오페이", "김영희 → 입출금통장(6649)")
        if (body.contains("→")) {
            val left = body.substringBefore("→").replace(Regex("\\([^)]*\\)"), "").trim()
            val right = body.substringAfter("→").replace(Regex("\\([^)]*\\)"), "").trim()
            val isOut = title.contains("출금")
            val picked = if (isOut && right.isNotEmpty()) right else if (!isOut && left.isNotEmpty()) left else ""
            if (picked.isNotEmpty() && !Regex("^(입출금통장|통장)$").matches(picked)) {
                return cleanMerchantName(picked)
            }
            if (left.isNotEmpty() && right.isNotEmpty()) {
                return cleanMerchantName("$left → $right")
            }
        }

        // 0.6 KakaoBank check card format ("체크카드(8348) | 지에스(GS)25 여의도", "체크카드(8348) | 주식회사 컬리페이 (K")
        if (body.contains("|") && Regex("(체크카드|신용카드)").containsMatchIn(body)) {
            val right = body.substringAfterLast("|").trim()
            val cleanedRight = cleanMerchantName(right)
            if (cleanedRight.isNotEmpty()) return cleanedRight
        }

        // 0.7 Woori Card format ("T:승인내역", "B:[일시불.승인(2031)]12/26 16:55\n15,100원\n누적:384,952원\n주식회사 현대백화점")
        if (appLow.contains("wooricard") || title.trim() in setOf("승인내역", "승인취소", "취소내역")) {
            val segs = bodyLines.flatMap { it.split(Regex("\\s+/\\s+")) }.map { it.trim() }.filter { it.isNotEmpty() }
            val picked = segs.lastOrNull { s ->
                !Regex("^\\[.*\\]|^[\\d,]+\\s*원$|누적|승인|취소|일시불|할부|\\d{1,2}[/.]\\d{1,2}").containsMatchIn(s)
            }
            if (!picked.isNullOrBlank()) {
                val c = cleanMerchantName(picked)
                if (c.isNotEmpty()) return c
            }
        }

        // 0.8 KB Card SMS format ("[Web발신] KB국민카드1234\n승인\n18,520 원(일시불)\n옥션\n고객명 가족명님\n승인시각 12/25 09:52\n누적 511,940원")
        if (body.contains("Web발신") || (bodyLines.size >= 4 && Regex("카드\\d{4}").containsMatchIn(body))) {
            val segs = bodyLines.flatMap { it.split(Regex("\\s+/\\s+")) }.map { it.trim() }.filter { it.isNotEmpty() }
            val picked = segs.firstOrNull { s ->
                !Regex("^\\[Web발신\\]|카드\\d{3,4}|^(승인|결제|취소|승인취소|일시불|할부)$|[\\d,]+\\s*원|고객명|승인시각|결제시각|누적|잔액|취소금액|\\d{1,2}[/.]\\d{1,2}\\s+\\d{1,2}:\\d{2}").containsMatchIn(s)
            }
            if (!picked.isNullOrBlank()) {
                val c = cleanMerchantName(picked)
                if (c.isNotEmpty()) return c
            }
        }

        // 0.85 Hyundai Card format ("T:현대카드", "B:홍길동 님, 현대 ZERO 승인 122,650원 일시불, 12/24 18:39\n코스트코코리아\n누적285,644원")
        if (appLow.contains("hyundaicard") && bodyLines.size >= 2) {
            val picked = bodyLines.firstOrNull { s ->
                !Regex("(승인|취소|일시불|할부|누적|잔액|님,|\\d{1,2}[/.]\\d{1,2}\\s+\\d{1,2}:\\d{2})").containsMatchIn(s)
            }
            if (!picked.isNullOrBlank()) {
                val c = cleanMerchantName(picked)
                if (c.isNotEmpty()) return c
            }
        }

        // 0.9 Lotte Card / clean-title format (T:"놉스 송도점", B:"611,600원 승인\n대한항공(3*2*)\n일시불, 12/27 14:18")
        val titleTrim = title.replace("\u200E", "").replace("\u200F", "").trim()
        val isGenericTitle = titleTrim.isEmpty() ||
            Regex("(?:카드|은행|페이|승인|결제|출금|입금|취소|알림|내역|Web발신|^\\d)").containsMatchIn(titleTrim)
        if (!isGenericTitle && bodyLines.isNotEmpty() && Regex("^[\\d,]+\\s*원\\s*(승인|결제|취소)").containsMatchIn(bodyLines.first())) {
            val c = cleanMerchantName(titleTrim)
            if (c.isNotEmpty()) return c
        }

        // 1. Dedicated clean parsing for Toss / MyData body formats
        //    e.g. "롯데카드 | 제일유통(일시불)"
        //         "SKYPASS 롯데카드 ・ 삼성전자(주)(일시불)\n보너스 포인트 적립 가능"
        //         "페이스페이 (SKYPASS 롯데카드, 일시불) · 제일유통"
        if (appLow.contains("toss") && body.isNotBlank()) {
            val bodyLine = bodyLines.firstOrNull().orEmpty()
                .replace(Regex("보너스\\s*포인트.*$"), "")
                .replace(Regex("\\((?:일시불|할부|체크|신용|주|유|재)[^)]*\\)"), "")
                .replace(Regex("\\([^)]*(?:카드|일시불|할부)[^)]*\\)"), "")
                .trim()
            val parts = bodyLine.split(Regex("\\s*[|・·]\\s*")).map { cleanMerchantName(it) }.filter { it.isNotEmpty() }
            val picked = parts.lastOrNull { p ->
                !Regex("(카드|페이스페이|토스페이|일시불|할부|체크|신용)$").containsMatchIn(p)
            }
            if (!picked.isNullOrBlank()) return picked
        }

        // 2. Hana Card slash format: "주식회사비케이알 / 신용(일시불,2*4*) / 12.23 17:43 / 누적이용금액..."
        if (body.contains(" / ") && Regex("(신용|체크|일시불|할부|누적이용)").containsMatchIn(body)) {
            val firstSeg = cleanMerchantName(body.substringBefore(" / "))
                .trim()
            if (firstSeg.length >= 2) return firstSeg
        }

        // 2.5 NaverPay format: "놉스 송도점에서 611,600원 결제되었습니다."
        val naverMatch = Regex("([^\\n]+?)에서\\s*[\\d,]+\\s*원\\s*결제").find(body.replace("\u200E", "").replace("\u200F", ""))
        if (naverMatch != null) {
            val cand = cleanMerchantName(naverMatch.groupValues[1])
            if (cand.isNotEmpty()) return cand
        }

        // 3. Explicit label format: "가맹점명: OO"
        val labelMatch = Regex("(?:가맹점명?|사용처|결제처|받는분|보낸분|상대방|입금자|출금처)\\s*[:：]\\s*([^()\\n\\r\\[\\]]+)").find(fullText)
        if (labelMatch != null) {
            val cand = cleanMerchantName(labelMatch.groupValues[1])
            if (cand.isNotEmpty()) return cand
        }

        // 4. Dash format: "결제 - OO"
        val dashMatch = Regex("(?:완료|결제|승인|취소|환불)\\s*-\\s*([^()\\n\\r]+)$").find(cleanedText)
        if (dashMatch != null) {
            val cand = cleanMerchantName(dashMatch.groupValues[1])
            if (cand.isNotEmpty()) return cand
        }

        // 5. General fallback stripping numbers (including comma-formatted amounts like "1,000")
        var candidate = cleanedText
            .replace(Regex("\\[[^\\]]+\\]"), " ")
            .replace(Regex("\\([^)]*\\)"), " ")
            .replace(Regex("（[^）]*）"), " ")
            .replace(Regex("\\d{1,4}[/.-]\\d{1,2}(?:[/.-]\\d{1,2})?\\s*\\d{1,2}:\\d{2}(?::\\d{2})?"), " ")
            .replace(Regex("\\d{1,2}:\\d{2}"), " ")
            .replace(Regex("[\\d,]+\\s*원"), " ")
            .replace(Regex("\\b\\d{2,}-\\d{2,}[-\\d*]+\\b"), " ")
            .replace(Regex("\\b[\\d,]{3,}\\b"), " ")
            .replace(Regex("[가-힣]\\*[가-힣*]?님?"), " ")
            .replace(Regex("(?:KB국민카드|국민카드|KB Pay|KB스타뱅킹|신한카드|신한SOL페이|신한SOL뱅크|현대카드|ZERO|삼성카드|SKYPASS|롯데카드|우리카드|우리WON뱅킹|하나카드|하나원큐|카카오뱅크|토스뱅크|네이버페이|카카오페이|프렌즈체크카드|입출금통장|통장|페이스페이|토스페이)"), " ")
            .replace(Regex("(?:^|\\s)(?:승인취소|결제취소|매입취소|부분취소|자동이체|신용승인|체크승인|오픈뱅킹출금|오픈뱅킹입금|오픈뱅킹|일시불|할부|승인|결제|출금|입금|이체|송금|취소|환불|완료|정상|포인트|머니|알림|안내|통지|내역|신용|체크)(?=\\s|$)"), " ")
            .replace(Regex("[|・·/→]+"), " ")
            .replace(Regex("\\s[\\d,]+$"), " ")

        candidate = cleanMerchantName(candidate)
        if (candidate.isNotEmpty()) return candidate
        return cleanMerchantName(title).ifEmpty { normalizeAppDisplayName(app).ifEmpty { "미확인가맹점" } }
    }

    private fun cleanMerchantName(str: String?): String {
        if (str.isNullOrBlank()) return ""
        return str
            .replace("\u200E", "")
            .replace("\u200F", "")
            .replace(Regex("[（(]\\s*(?:주|유|재|사|복|합)\\s*[）)]"), "")
            .replace(Regex("주식회사|유한회사|㈜"), "")
            .replace(Regex("\\s*\\([^)]{0,4}$"), "") // strip truncated trailing "(" like "컬리페이 (K"
            .replace(Regex("_+$"), "")
            .replace(Regex("^[\\s:\\-/·|,・→]+|[\\s:\\-/·|,・→]+$"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(60)
    }
}
