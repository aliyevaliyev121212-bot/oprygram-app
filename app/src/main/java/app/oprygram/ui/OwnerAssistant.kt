package app.oprygram.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Значения, которые помощник подставляет в формы OWNER-панели. */
data class OwnerDraft(
    val version: Long = 0L,
    val targetSection: Int? = null,
    val supply: String? = null,
    val price: String? = null,
    val username: String? = null,
    val stars: String? = null,
    val days: String? = null,
    val note: String? = null,
)

/** Ответ помощника: пояснение, шаги и кнопка перехода к подготовленной форме. */
data class OwnerAssistantReply(
    val text: String,
    val steps: List<String> = emptyList(),
    val draft: OwnerDraft? = null,
    val actionLabel: String? = null,
    val targetSection: Int? = null,
)

private data class AssistantChatItem(
    val fromUser: Boolean,
    val reply: OwnerAssistantReply,
)

private val ASSISTANT_EXAMPLES = listOf(
    "Выпустить 100 штук за 1000 звёзд",
    "Начислить 500 звёзд @username",
    "Выдать Premium на 30 дней @username",
    "Начислить 100 звёзд всем",
)

private val ASSISTANT_GREETING = OwnerAssistantReply(
    text = "Привет! Я помощник OWNER-панели. Опишите задачу своими словами — я составлю план и сам заполню поля нужной формы.",
    steps = listOf(
        "Например: «хочу выпустить 100 штук за 1000 звёзд»",
        "Или нажмите на готовый пример ниже",
        "Ничего не выполняется без вашего подтверждения",
    ),
)

/**
 * Разбор естественно-языковой заявки владельца без внешних сервисов:
 * работает офлайн, не имеет доступа к API и только готовит форму + шаги.
 */
fun understandOwnerRequest(input: String): OwnerAssistantReply {
    val text = input.lowercase().replace('ё', 'е').trim()
    val username = Regex("@([a-z0-9_]{3,64})").find(text)?.groupValues?.get(1)

    fun numberNear(keywords: List<String>): Long? {
        for (kw in keywords) {
            val before = Regex("([0-9][0-9\\s.,]*)\\s*(?:[^a-zа-я0-9]{0,3}\\s*)?$kw").find(text)
            before?.groupValues?.get(1)?.filter(Char::isDigit)?.toLongOrNull()?.takeIf { it > 0 }?.let { return it }
            val after = Regex("$kw[^0-9]{0,20}([0-9][0-9\\s.,]*)").find(text)
            after?.groupValues?.get(1)?.filter(Char::isDigit)?.toLongOrNull()?.takeIf { it > 0 }?.let { return it }
        }
        return null
    }

    val supply = numberNear(listOf("штук", "шт", "тираж", "лимит", "количеств"))
    val price = numberNear(listOf("звезд", "stars", "★", "цен"))
    val stars = numberNear(listOf("звезд", "stars", "★"))
    val days = numberNear(listOf("дне", "дня", "дней", "day"))
    val toEveryone = text.contains("всем") || text.contains("всех пользовател")

    // Массовая выдача всегда требует явного подтверждения в диалоге.
    if (toEveryone && (stars != null || text.contains("звезд") || text.contains("подарок"))) {
        val amount = stars?.toString()
        return OwnerAssistantReply(
            text = if (amount != null) {
                "Подготовил массовое начисление: по $amount ★ каждому пользователю."
            } else {
                "Подготовил массовую выдачу всем пользователям сети."
            },
            steps = listOf(
                "Откройте раздел «Экономика» → «Массовая выдача всем пользователям»",
                if (amount != null) "Поле «STARS каждому пользователю» уже заполнено: $amount" else "Укажите количество STARS или выберите модель подарка",
                "Нажмите «Начислить STARS всем» и подтвердите операцию в диалоге",
            ),
            draft = OwnerDraft(targetSection = OWNER_SECTION_ECONOMY, stars = amount, note = "Массовая выдача"),
            actionLabel = "Открыть массовую выдачу",
            targetSection = OWNER_SECTION_ECONOMY,
        )
    }

    // Выпуск серии подарков / новой модели: «выпустить 100 штук за 1000 звёзд».
    val isRelease = listOf("выпуст", "тираж", "сери", "модел", "подарок", "подарк", "нфт", "коллекц")
        .any { text.contains(it) }
    if (isRelease && (supply != null || price != null || text.contains("выпуст"))) {
        val supplyText = supply?.toString()
        val priceText = price?.toString()
        val summary = when {
            supplyText != null && priceText != null -> "Отлично! Помогу выпустить тираж: $supplyText шт. по $priceText ★ за штуку."
            supplyText != null -> "Отлично! Тираж $supplyText шт. флажком отмечен. Уточните цену в звёздах, например «за 1000 звёзд»."
            priceText != null -> "Отлично! Цена $priceText ★ отмечена. Уточните тираж, например «100 штук»."
            else -> "Помогу создать новую модель подарка. Уточните тираж и цену: «выпустить 100 штук за 1000 звёзд»."
        }
        return OwnerAssistantReply(
            text = summary,
            steps = listOf(
                "Откройте «Каталог» → «Новая модель подарка»",
                "Выберите коллекцию, введите название и загрузите изображение",
                "Лимит тиража и цена уже подставлены — проверьте и нажмите «Создать подарок»",
            ),
            draft = OwnerDraft(targetSection = OWNER_SECTION_CATALOG, supply = supplyText, price = priceText, note = "Выпуск подарков"),
            actionLabel = "Заполнить форму подарка",
            targetSection = OWNER_SECTION_CATALOG,
        )
    }

    // Выдача Premium.
    if (text.contains("премиум") || text.contains("premium")) {
        val daysText = (days ?: 30).toString()
        return OwnerAssistantReply(
            text = if (username != null) {
                "Подготовил выдачу Premium на $daysText дней пользователю @$username."
            } else {
                "Подготовил выдачу Premium на $daysText дней. Укажите username получателя."
            },
            steps = listOf(
                "Откройте «Экономика» → «Операции с пользователем»",
                "Проверьте username и срок Premium — они уже подставлены",
                "Нажмите «Выдать Premium»",
            ),
            draft = OwnerDraft(targetSection = OWNER_SECTION_ECONOMY, username = username, days = daysText, note = "Выдача Premium"),
            actionLabel = "Открыть выдачу Premium",
            targetSection = OWNER_SECTION_ECONOMY,
        )
    }

    // Начисление / списание звёзд.
    if (stars != null && (text.contains("звезд") || text.contains("stars") || text.contains("★"))) {
        val amountText = stars.toString()
        val isDeduct = text.contains("списа") || text.contains("минус")
        return OwnerAssistantReply(
            text = if (username != null) {
                "Подготовил ${if (isDeduct) "списание" else "начисление"} $amountText ★ для @$username."
            } else {
                "Подготовил ${if (isDeduct) "списание" else "начисление"} $amountText ★. Укажите username получателя через @."
            },
            steps = listOf(
                "Откройте «Экономика» → «Операции с пользователем»",
                if (isDeduct) "Перед нажатием поставьте минус перед суммой: -$amountText" else "Проверьте username и сумму — они уже подставлены",
                "Нажмите «Начислить / списать STARS»",
            ),
            draft = OwnerDraft(
                targetSection = OWNER_SECTION_ECONOMY,
                username = username,
                stars = if (isDeduct) "-$amountText" else amountText,
                note = "Операция со звёздами",
            ),
            actionLabel = "Открыть операцию со звёздами",
            targetSection = OWNER_SECTION_ECONOMY,
        )
    }

    // Переходы к остальным разделам по смыслу запроса.
    val target = when {
        text.contains("админ") || text.contains("admin") || text.contains("права") || text.contains("рол") -> OWNER_SECTION_ADMIN to "Настройка ролей ADMIN и прав доступа"
        text.contains("бот") -> OWNER_SECTION_BOTS to "Управление ботами каталога"
        text.contains("apk") || text.contains("релиз") || text.contains("сборк") || text.contains("обновлен") -> OWNER_SECTION_APK to "Публикация APK-релиза"
        text.contains("жалоб") || text.contains("модерац") || text.contains("маркет") -> OWNER_SECTION_MARKET to "Модерация Marketplace"
        text.contains("регион") || text.contains("номер") -> OWNER_SECTION_REGIONS to "Настройка регионов и цен номеров"
        text.contains("журнал") || text.contains("аудит") || text.contains("лог") -> OWNER_SECTION_AUDIT to "Журнал действий OWNER"
        text.contains("пользовател") || text.contains("бан") || text.contains("поиск") -> OWNER_SECTION_USERS to "Поиск и управление пользователями"
        text.contains("экономик") || text.contains("настройк") || text.contains("комисси") || text.contains("бонус") -> OWNER_SECTION_ECONOMY to "Настройки экономики"
        text.contains("каталог") || text.contains("коллекц") -> OWNER_SECTION_CATALOG to "Каталог подарков и коллекций"
        else -> null
    }
    if (target != null) {
        return OwnerAssistantReply(
            text = "Открою раздел «${OWNER_SECTIONS[target.first]}» — ${target.second.lowercase()}.",
            steps = listOf("Все изменения применяются только после нажатия кнопки в форме"),
            draft = OwnerDraft(targetSection = target.first, note = target.second),
            actionLabel = "Перейти в раздел",
            targetSection = target.first,
        )
    }

    return OwnerAssistantReply(
        text = "Я могу помочь с выпуском подарков, звёздами, Premium, админками, ботами и APK. Напишите задачу своими словами или выберите пример ниже.",
        steps = listOf(
            "«Выпустить 100 штук за 1000 звёзд» — подготовлю модель подарка",
            "«Начислить 500 звёзд @username» — подготовлю начисление",
            "«Выдать Premium на 30 дней @username» — подготовлю выдачу",
        ),
    )
}

@Composable
internal fun OwnerAssistantSection(onApply: (OwnerAssistantReply) -> Unit) {
    var input by rememberSaveable { mutableStateOf("") }
    var messages by remember {
        mutableStateOf(listOf(AssistantChatItem(fromUser = false, reply = ASSISTANT_GREETING)))
    }

    fun send(text: String) {
        val clean = text.trim()
        if (clean.isBlank()) return
        val reply = understandOwnerRequest(clean)
        messages = messages + AssistantChatItem(true, OwnerAssistantReply(clean)) + AssistantChatItem(false, reply)
        input = ""
    }

    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Icon(
                    Icons.Filled.SmartToy,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(10.dp).size(24.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Text("OWNER-помощник", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    "Понимает задачи своими словами и готовит формы",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(
            "Работает офлайн: не трогает балансы и не публикует ничего без вашего подтверждения.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    SectionCard {
        Text("Попробуйте спросить", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ASSISTANT_EXAMPLES.forEach { sample ->
                FilterChip(
                    selected = false,
                    onClick = { send(sample) },
                    label = { Text(sample) },
                )
            }
        }
    }

    SectionCard {
        messages.forEach { item ->
            val bubbleColor = if (item.fromUser) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surface
            }
            val align = if (item.fromUser) Alignment.End else Alignment.Start
            Row(Modifier.fillMaxWidth(), horizontalArrangement = if (item.fromUser) Arrangement.End else Arrangement.Start) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth(0.94f)
                        .background(bubbleColor, RoundedCornerShape(16.dp))
                        .padding(12.dp),
                    horizontalAlignment = align,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        item.reply.text,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (item.fromUser) FontWeight.Medium else FontWeight.Normal,
                    )
                    item.reply.steps.forEachIndexed { idx, step ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(
                                Icons.Filled.Done,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp).padding(top = 2.dp),
                            )
                            Text(
                                "${idx + 1}. $step",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    if (!item.fromUser && item.reply.actionLabel != null) {
                        Button(
                            onClick = { onApply(item.reply) },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("${item.reply.actionLabel} →") }
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = { Text("Например: выпустить 100 штук за 1000 звёзд") },
                modifier = Modifier.weight(1f),
                maxLines = 3,
                shape = RoundedCornerShape(16.dp),
            )
            FilledIconButton(
                onClick = { send(input) },
                enabled = input.isNotBlank(),
                modifier = Modifier.size(48.dp),
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Отправить")
            }
        }
    }
}
