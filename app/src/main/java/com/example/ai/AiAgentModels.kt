package com.example.ai

import com.example.model.TradingCard
import com.example.model.formatUsdCents
import com.example.network.ApiCredentialsConfig
import java.util.Locale

enum class AiProvider(
    val displayName: String,
    val modelId: String,
    val secretKeyName: String,
    val isBuiltIn: Boolean,
) {
    GEMINI(
        displayName = "Gemini",
        modelId = "gemini-4-hydrogen",
        secretKeyName = "Firebase AI",
        isBuiltIn = true,
    ),
    CHATGPT(
        displayName = "ChatGPT",
        modelId = "gpt-6.3-astra",
        secretKeyName = "OPENAI_API_KEY",
        isBuiltIn = false,
    ),
    CLAUDE(
        displayName = "Claude",
        modelId = "claude-opus-5-5",
        secretKeyName = "ANTHROPIC_API_KEY",
        isBuiltIn = false,
    ),
    GROK(
        displayName = "Grok",
        modelId = "grok-4.7",
        secretKeyName = "XAI_API_KEY",
        isBuiltIn = false,
    );

    fun isConfigured(): Boolean = when (this) {
        GEMINI -> true
        CHATGPT -> ApiCredentialsConfig.isOpenAiConfigured()
        CLAUDE -> ApiCredentialsConfig.isAnthropicConfigured()
        GROK -> ApiCredentialsConfig.isXAiConfigured()
    }
}

enum class AiPipelineMode(
    val label: String,
    val description: String,
) {
    ENSEMBLE_SYNTHESIS(
        label = "Ensemble 4×",
        description = "Queries enabled LLMs in parallel and synthesizes one unified answer",
    ),
    PARALLEL_COMPARE(
        label = "Parallel",
        description = "Queries enabled LLMs in parallel so you can inspect every reply",
    ),
    FAST_SINGLE(
        label = "Fast Gemini",
        description = "Single-pass streaming answer via built-in Firebase AI",
    ),
    DEEP_RESEARCH(
        label = "Deep Search",
        description = "Gemini 4 Hydrogen • high thinking, Google Search grounding & 65K output tokens",
    ),
}

enum class AiAgentSkill(
    val label: String,
    val systemDirective: String,
    val starterPrompts: List<String>,
) {
    ALL_AROUND(
        label = "All-Around",
        systemDirective = "Act as the master CardSync copilot covering trading card identification, " +
            "spreadsheet formulas, Excel/Sheets import-export, pricing strategy, listing copy, " +
            "URL inventory tracking, batch uploads, and multi-marketplace workflows.",
        starterPrompts = listOf(
            "Audit my current inventory and highlight the 3 highest-ROI pricing or workflow actions.",
            "Write a formula for the active cell to compute net profit after eBay fees.",
            "Draft a crisp listing description for my selected card and suggest a fair ask price.",
        ),
    ),
    PHOTO_GRADING(
        label = "Photo & Grade",
        systemDirective = "Inspect attached trading card or sports card photos closely: identify " +
            "character/player, set, year, card number, holo/foil variant, centering (L/R, T/B), " +
            "corners, edges, surface, estimated raw condition (Mint to Damaged), and photo quality " +
            "tips for pure-white studio framing. Be honest about what cannot be verified from a single angle.",
        starterPrompts = listOf(
            "Identify this attached card photo, inspect condition details, and create an Add Card action.",
            "Check centering, corners, and edges on this card and advise whether to sell raw or grade.",
            "Give me quick lighting and framing tips to eliminate glare on foil and holo cards.",
        ),
    ),
    LISTING_COPY(
        label = "Listing Copy",
        systemDirective = "Write accurate, high-converting marketplace titles and descriptions for " +
            "Pokemon, TCG, and sports cards. Include the CardSync standardized line " +
            "'<Name> <Year> <Set> edition in <Condition> condition' when relevant, concise bullet " +
            "details, accurate shipping/packaging notes, and clean keyword tags without hype or false claims. " +
            "Keep descriptions under 1,100 characters when emitting an update_description action.",
        starterPrompts = listOf(
            "Write a polished eBay + TCGPlayer description for my selected card and prepare a 1-tap update.",
            "Generate 10 high-intent lowercase search tags for the selected card.",
            "Rewrite the selected card description cleanly for Facebook Marketplace local pickup.",
        ),
    ),
    PRICING_QUANT(
        label = "Pricing Quant",
        systemDirective = "Specialize in trading card valuation, comp analysis, median vs mean bias, " +
            "condition multipliers, PSA/BGS/CGC grading EV (grading fee + turnaround vs raw price), " +
            "undercut positioning, and profit-target ask prices. Show exact arithmetic step by step.",
        starterPrompts = listOf(
            "Calculate raw-vs-graded expected value for the selected card across PSA 8, 9, and 10.",
            "Suggest an optimal ask price for my selected card targeting at least 35% net margin after fees.",
            "Compare eBay vs TCGPlayer vs Mercari net payout for a \$100 sale.",
        ),
    ),
    FORMULA_ENGINEER(
        label = "Formulas & Math",
        systemDirective = "You are an expert Excel, Google Sheets, and high-precision math engineer. " +
            "CardSync's formula engine uses 34-digit arbitrary-exponent BigDecimal arithmetic (supports " +
            "huge powers like 10^10000 and FACT up to 2000) and Excel/Sheets functions: SUM, SUMIF, " +
            "SUMIFS, SUMPRODUCT, AVERAGE, MEDIAN, STDEV, VLOOKUP, XLOOKUP, INDEX/MATCH, IF, IFS, " +
            "IFERROR, LET, PMT, FV, PV, NPV, IRR, ROI, MARGIN, MARKUP, PROFIT, NETPROFIT, BREAKEVEN, " +
            "EBAYFEE, TCGFEE, MERCARIFEE, REGEXMATCH, IMAGE, HYPERLINK, DATE, DATEDIF. " +
            "Built-in columns: A=Photo, B=Title, C=Character, D=Set, E=Year, F=Number, G=Condition, " +
            "H=Category, I=Game, J=Description, K=SKU, L=Qty, M=Cost, N=Median, O=Ask, P=Total Cost, " +
            "Q=Est Fees, R=Net Profit, S=ROI, T=Margin, U=URL, V=Tags, W=Status, X=Action. " +
            "Data rows start at row 2. Default variables: FEE_RATE, PAYMENT_FIXED, SHIPPING_COST, TAX_RATE, TARGET_MARGIN, EBAY_FEE_RATE, TCG_FEE_RATE, MERCARI_FEE_RATE. " +
            "When emitting set_cell_formula, always start formulas with '=' and keep them portable to Excel/Sheets when possible.",
        starterPrompts = listOf(
            "Put a break-even price formula in the selected row's Ask column covering fees and shipping.",
            "Write a dynamic IF formula that prices 5% under Median for cards over \$50 and matches Median below.",
            "Show how to compute compound portfolio value over 25 years and astronomical scale math cleanly.",
        ),
    ),
    SHEET_AUTOMATION(
        label = "Sheet Ops",
        systemDirective = "Help structure, organize, and import/export CardSync workbooks with " +
            "Microsoft Excel (.xlsx with live formulas & embedded photos), Google Sheets (published/shared " +
            "CSV URLs or .xlsx), CSV, custom columns, named variables, and SKU conventions.",
        starterPrompts = listOf(
            "Design a clean custom column layout for grading tracking, binder slot, and purchase source.",
            "Explain the fastest way to migrate a Google Sheet into CardSync without losing formulas.",
            "Prepare an Excel .xlsx export action and verify what gets included in each tab.",
        ),
    ),
    POKEMON_TCG(
        label = "Pokemon & TCG",
        systemDirective = "Deep specialist in Pokemon TCG (WotC Base/Jungle/Fossil/Neo/e-Card through " +
            "Scarlet & Violet and current eras), One Piece, Lorcana, MTG, and Yu-Gi-Oh!. Know 1st Edition " +
            "vs Shadowless vs Unlimited, Reverse Holo, Illustration Rare, SIR, Alt Art, set numbering, " +
            "promos, and collector terminology. Never guess an ambiguous print without flagging what to verify.",
        starterPrompts = listOf(
            "Check the selected Pokemon card for key edition/print details buyers always verify.",
            "Explain the exact visual clues to separate Shadowless, 1st Edition, and Unlimited WotC cards.",
            "Suggest set-specific tags and pricing tiers for modern Illustration Rares.",
        ),
    ),
    SPORTS_CARDS(
        label = "Sports Cards",
        systemDirective = "Deep specialist in baseball, basketball, football, hockey, and soccer cards " +
            "(Topps, Bowman, Panini Prizm/Optic/Select, Upper Deck, vintage PSA). Know parallels, " +
            "refractors, serial numbering, rookie card (RC) conventions, Chrome vs Paper, and on-card vs sticker autos.",
        starterPrompts = listOf(
            "Draft a sports-card collector listing description for my selected card (no TCGPlayer mention).",
            "Explain how to label Prizm/Optic parallels and serial numbers cleanly in my SKU column.",
            "Outline the best listing timing around playoffs, drafts, and call-ups.",
        ),
    ),
    URL_SYNC(
        label = "URL Sync",
        systemDirective = "Help link, organize, and track external public HTTP/HTTPS inventory URLs " +
            "(Shopify storefronts, eBay listings, TCGPlayer pages, Mercari, Whatnot, and shared/published " +
            "Google Sheets CSV links). Explain clearly that only public http/https URLs can be checked and " +
            "emit add_linked_url actions when the user supplies a concrete URL.",
        starterPrompts = listOf(
            "How do I publish a Google Sheet tab as a CSV link so CardSync can track and import it?",
            "Set up a URL tracking workflow for my Shopify, eBay, and TCGPlayer storefronts.",
            "Review how CardSync extracts live price and stock hints from linked storefront URLs.",
        ),
    ),
    CROSS_LISTING(
        label = "Cross-Listing",
        systemDirective = "Guide multi-platform selling across Shopify, eBay, TCGPlayer (TCG only, " +
            "not Sports), Mercari, and Facebook Marketplace. Cover listing hygiene, preventing double-sells, " +
            "bundle shipping, SKU mapping, and 1-click batch publishing in CardSync.",
        starterPrompts = listOf(
            "Recommend the best marketplace order to cross-list my current inventory without double-selling.",
            "Open the Batch Manager workflow and give me a pre-publish checklist for 20 cards.",
            "Compare eBay, TCGPlayer, Mercari, and Facebook Marketplace for under-\$20 singles vs slabs.",
        ),
    ),
    PORTFOLIO_ANALYTICS(
        label = "Portfolio",
        systemDirective = "Analyze collection/inventory metrics: total ask value, cost basis, " +
            "unrealized profit, ROI distribution, capital concentration, dead-stock risk, turn rate, " +
            "and actionable restock/liquidation decisions based strictly on the provided workspace snapshot.",
        starterPrompts = listOf(
            "Break down my portfolio's cost basis, ask value, and unrealized margin from this snapshot.",
            "Give me 5 Excel formulas to track portfolio concentration and top-performing sets.",
            "Suggest a monthly rebalancing and markdown plan for slow-moving inventory.",
        ),
    ),
    FEE_TAX_MATH(
        label = "Fees & Tax",
        systemDirective = "Calculate marketplace fees (eBay, TCGPlayer, Mercari, Shopify, payment processing), " +
            "shipping supplies, and profit/loss bookkeeping formulas for resellers. Note that tax math " +
            "is informational bookkeeping assistance, not licensed CPA/legal advice.",
        starterPrompts = listOf(
            "Compute exact take-home profit and breakeven across eBay (13.25%+\$0.30) vs Mercari vs TCGPlayer.",
            "Recommend named spreadsheet variables for FEE_RATE, PAYMENT_FIXED, SHIPPING_COST, and TAX_RATE.",
            "Write a clean spreadsheet formula to reserve estimated self-employment/income tax per sale.",
        ),
    ),
    DATA_CLEANUP(
        label = "Data Cleanup",
        systemDirective = "Spot and fix messy spreadsheet data: inconsistent conditions, duplicate SKUs, " +
            "missing card numbers, dirty tags, currency strings in numeric columns, and inconsistent titles. " +
            "Provide concrete TRIM/PROPER/SUBSTITUTE/REGEXREPLACE formulas and cleanup checklists.",
        starterPrompts = listOf(
            "Give me spreadsheet formulas to standardize titles, trim whitespace, and build clean SKUs.",
            "Check my selected card's fields for anything missing or inconsistent before publishing.",
            "How should I clean an exported CSV from another tool before importing into CardSync?",
        ),
    ),
    BUYER_MESSAGES(
        label = "Buyer Comms",
        systemDirective = "Draft concise, polite, professional replies to buyer questions, lowball offers, " +
            "bundle requests, combined shipping inquiries, condition photo requests, and shipping/return " +
            "updates. Stay firm on margins while keeping tone friendly and trustworthy.",
        starterPrompts = listOf(
            "Draft a polite counteroffer to a 40% lowball bid on my selected card.",
            "Write a quick friendly message offering a 10% bundle discount with combined tracked shipping.",
            "Draft a shipping confirmation note explaining penny sleeve, top loader, and ding defender packing.",
        ),
    ),
}

data class GroundingSource(
    val title: String,
    val uri: String,
)

data class ProviderReply(
    val provider: AiProvider,
    val modelId: String,
    val text: String,
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val totalTokens: Int = 0,
    val latencyMs: Long = 0L,
    val error: String? = null,
    val groundingSources: List<GroundingSource> = emptyList(),
    val searchQueries: List<String> = emptyList(),
) {
    val isSuccess: Boolean get() = error == null && text.isNotBlank()
}

sealed interface AgentAction {
    val id: String
    val buttonLabel: String

    data class SetCellFormula(
        override val id: String,
        val cellRef: String,
        val formula: String,
        val label: String,
    ) : AgentAction {
        override val buttonLabel: String
            get() = label.ifBlank { "Set $cellRef" }
    }

    data class UpdateCardDescription(
        override val id: String,
        val description: String,
    ) : AgentAction {
        override val buttonLabel: String get() = "Apply Description"
    }

    data class UpdateCardPricing(
        override val id: String,
        val askDollars: Double?,
        val costDollars: Double?,
        val medianDollars: Double?,
    ) : AgentAction {
        override val buttonLabel: String
            get() = buildString {
                append("Update ")
                val parts = buildList {
                    if (askDollars != null) add("Ask \$${String.format(Locale.US, "%.2f", askDollars)}")
                    if (costDollars != null) add("Cost \$${String.format(Locale.US, "%.2f", costDollars)}")
                    if (medianDollars != null) add("Med \$${String.format(Locale.US, "%.2f", medianDollars)}")
                }
                append(parts.joinToString(" / ").ifBlank { "Pricing" })
            }
    }

    data class AddCardRow(
        override val id: String,
        val title: String,
        val character: String,
        val cardSet: String,
        val year: Long,
        val cardNumber: String,
        val condition: String,
        val game: String,
        val category: String,
        val description: String,
        val askDollars: Double,
        val costDollars: Double,
        val qty: Long,
        val tags: List<String>,
    ) : AgentAction {
        override val buttonLabel: String
            get() = "Add \"${title.take(24)}\""
    }

    data class AddLinkedUrl(
        override val id: String,
        val label: String,
        val url: String,
    ) : AgentAction {
        override val buttonLabel: String
            get() = "Track URL: ${label.take(20)}"
    }

    data class RunPriceSync(
        override val id: String,
    ) : AgentAction {
        override val buttonLabel: String get() = "Run Price Sync"
    }

    data class ExportXlsx(
        override val id: String,
    ) : AgentAction {
        override val buttonLabel: String get() = "Export Excel (.xlsx)"
    }

    data class NavigateTab(
        override val id: String,
        val tabName: String,
    ) : AgentAction {
        override val buttonLabel: String
            get() = "Open ${tabName.lowercase(Locale.US).replaceFirstChar { it.titlecase(Locale.US) }}"
    }

    data class OpenBatchManager(
        override val id: String,
    ) : AgentAction {
        override val buttonLabel: String get() = "Open Batch Manager"
    }
}

data class ChatHistoryTurn(
    val isUser: Boolean,
    val text: String,
)

data class AgentMessage(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val attachedImagePath: String? = null,
    val skill: AiAgentSkill = AiAgentSkill.ALL_AROUND,
    val pipelineMode: AiPipelineMode = AiPipelineMode.ENSEMBLE_SYNTHESIS,
    val providerReplies: List<ProviderReply> = emptyList(),
    val synthesizedModel: String? = null,
    val totalTokens: Int = 0,
    val latencyMs: Long = 0L,
    val actions: List<AgentAction> = emptyList(),
    val executedActionIds: Set<String> = emptySet(),
    val notice: String? = null,
    val groundingSources: List<GroundingSource> = emptyList(),
    val searchQueries: List<String> = emptyList(),
    val timestampMs: Long = System.currentTimeMillis(),
)

data class AgentContextSnapshot(
    val currentTab: String,
    val totalCards: Int,
    val totalAskValueCents: Long,
    val totalCostCents: Long,
    val linkedUrlCount: Int,
    val selectedCard: TradingCard?,
    val activeCellRef: String?,
    val activeRowNumber: Int?,
    val variables: Map<String, String>,
) {
    fun summaryPillText(): String = buildString {
        append("$totalCards card")
        if (totalCards != 1) append("s")
        selectedCard?.let {
            append(" • ")
            append(it.title.take(18))
        }
        activeCellRef?.let {
            append(" • ")
            append(it)
        }
    }

    fun toPromptBlock(): String = buildString {
        appendLine("Current Tab: $currentTab")
        appendLine("Inventory Count: $totalCards cards")
        appendLine("Total Ask Value: ${formatUsdCents(totalAskValueCents)}")
        appendLine("Total Cost Basis: ${formatUsdCents(totalCostCents)}")
        appendLine("Unrealized Gross Spread (Ask - Cost): ${formatUsdCents(totalAskValueCents - totalCostCents)}")
        appendLine("Tracked Linked URLs: $linkedUrlCount")
        if (!activeCellRef.isNullOrBlank()) {
            appendLine("Active Spreadsheet Cell: $activeCellRef (row ${activeRowNumber ?: "?"})")
        }
        if (variables.isNotEmpty()) {
            val varsStr = variables.entries.take(20).joinToString(", ") { "${it.key}=${it.value}" }
            appendLine("Named Variables: $varsStr")
        }
        selectedCard?.let { c ->
            appendLine("Selected Card:")
            appendLine("  Title: ${c.title}")
            appendLine("  Character/Player: ${c.characterOrPlayer} | Set: ${c.cardSet} | Year: ${c.releaseYear} | #: ${c.cardNumber.ifBlank { "-" }}")
            appendLine("  Category: ${c.category} | Game/Sport: ${c.sportOrGame} | Condition: ${c.condition}")
            appendLine("  SKU: ${c.sku.ifBlank { "-" }} | Qty: ${c.quantity} | Status: ${c.listingStatus}")
            appendLine("  Cost: ${formatUsdCents(c.costBasisCents)} | Median: ${formatUsdCents(c.medianPriceCents)} | Ask: ${formatUsdCents(c.listedPriceCents)}")
            appendLine("  Description: ${c.formattedDescription.take(400)}")
            if (c.listingUrl.isNotBlank()) appendLine("  URL: ${c.listingUrl}")
            if (c.tags.isNotEmpty()) appendLine("  Tags: ${c.tags.joinToString(", ")}")
            if (c.cellFormulas.isNotEmpty()) {
                val fStr = c.cellFormulas.entries.take(10).joinToString("; ") { "${it.key}=${it.value}" }
                appendLine("  Cell Formulas: $fStr")
            }
        } ?: appendLine("Selected Card: None")
    }.trim()
}
