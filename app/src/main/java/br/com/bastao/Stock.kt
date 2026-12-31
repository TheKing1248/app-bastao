package br.com.bastao

/** As tarefas do aplicativo, com os nomes e a ordem do programa do computador. [key] é o modo no banco dele. */
enum class Mode(val key: String) {
    ENTRY("entrada"), EXIT("saida"), CHECK("conferencia"),
    /** Consulta dos brincos. */
    TAGS(""),
    COUNTING(""),
    /** Manejo. */
    HANDLING(""),
    /** Venda de gado, com a balança. */
    SELLING(""),
    /** Pesar animais sem número: só a lista de pesos. */
    ONLY_WEIGHING(""),
    /** Consulta dos animais. */
    ANIMALS(""),
    /** Pontos da fazenda, marcados com o GPS. */
    POINTS(""),
    /** A tela inicial, com os três botões. */
    HOME("");

    /** Entrada, Saída e Conferência gravam sessões. */
    val hasSessions get() = key.isNotEmpty()

    /** O botão da tela inicial que leva a esta tarefa. As abas mostram só as do mesmo botão. */
    val area get() = when (this) {
        ENTRY, EXIT, CHECK, TAGS -> Area.STOCK
        COUNTING, HANDLING, SELLING, ONLY_WEIGHING, ANIMALS -> Area.CATTLE
        POINTS -> Area.FIELD
        HOME -> Area.HOME
    }
}

/** Os três botões da tela inicial, e ela mesma. */
enum class Area { HOME, STOCK, CATTLE, FIELD }

/** Situação de um brinco, como no banco do computador. */
object TagStatus {
    const val IN_STOCK = "ativo"
    const val ON_ANIMAL = "aplicado"
    /** Motivos de saída. */
    val REASONS = listOf("removido", "vendido", "morto", "perdido")

    fun describe(status: String) = when (status) {
        IN_STOCK -> "Em estoque"
        ON_ANIMAL -> "Num animal"
        else -> status.replaceFirstChar { it.uppercase() }
    }
}

/** Um brinco do estoque: o que veio do computador, já com o que foi feito no celular e ainda não chegou lá. */
data class StockTag(
    /** A chave do computador: 15 dígitos (chip) ou V-COR-NÚMERO. */
    val key: String,
    val status: String,
    val lot: String = "",
    val info: TagInfo = TagInfo(),
) {
    val label: Label get() = Label.ofTag(key)
}

/** Informações extras do brinco. */
data class TagInfo(
    val visualNumber: String = "",
    val description: String = "",
    val place: String = "",
    val note: String = "",
    val updatedAt: Long = 0,
) {
    val values get() = listOf(visualNumber, description, place, note)

    companion object {
        /** Os nomes no arquivo de troca, na ordem de [values]. */
        val FIELDS = listOf("numero_visual", "descricao", "local", "observacao")
        fun of(values: List<String>, updatedAt: Long) = TagInfo(values[0], values[1], values[2], values[3], updatedAt)
    }
}

/**
 * O que uma leitura faz no estoque, com as regras de inventario/estoque.py. É só a previsão do celular:
 * quem decide é o computador, quando o arquivo chega.
 */
enum class StockResult(val key: String, val hasEffect: Boolean = false) {
    ADDED("adicionado", true),
    READDED("readicionado", true),
    ALREADY_IN("ja_no_estoque"),
    REMOVED("removido", true),
    ALREADY_OUT("ja_fora"),
    FOUND("encontrado", true),
    INACTIVE("inativo"),
    NOT_REGISTERED("nao_cadastrado"),
    ON_ANIMAL("no_animal"),
    /** O celular ainda não recebeu o estoque: guarda a leitura para o computador conferir. */
    NOTED("anotado", true);

    companion object {
        fun of(key: String) = entries.first { it.key == key }

        /** [status] é nulo quando o brinco não está cadastrado; [stockKnown], se o estoque já veio do computador. */
        fun evaluate(mode: Mode, status: String?, stockKnown: Boolean): StockResult = when {
            status == TagStatus.ON_ANIMAL && mode != Mode.CHECK -> ON_ANIMAL
            mode == Mode.ENTRY -> when (status) {
                null -> ADDED
                TagStatus.IN_STOCK -> ALREADY_IN
                else -> READDED
            }
            status == null -> if (stockKnown) NOT_REGISTERED else NOTED
            mode == Mode.EXIT -> if (status == TagStatus.IN_STOCK) REMOVED else ALREADY_OUT
            else -> if (status == TagStatus.IN_STOCK) FOUND else INACTIVE
        }
    }
}

data class Session(
    val id: Long,
    val mode: Mode,
    val name: String,
    val startedAt: Long,
    /** Nulo: em andamento. */
    val finishedAt: Long?,
    /** Já saiu num arquivo: não pode mais ser continuada. */
    val sent: Boolean,
    /** O computador confirmou que ela chegou. */
    val received: Boolean,
    /** Leituras que fizeram o que o modo faz. */
    val done: Int,
    val total: Int,
)

data class Reading(
    val id: Long,
    val key: String,
    val readAt: Long,
    val result: StockResult,
    val lot: String = "",
    val place: String = "",
    /** Motivo da saída. */
    val reason: String = "",
    val chipType: String = "",
    /** A linha como o bastão mandou; vazia quando o número foi digitado. */
    val rawLine: String = "",
) {
    val label: Label get() = Label.ofTag(key)
    val temperature: Double? get() = TagParser.temperature(rawLine)
}
