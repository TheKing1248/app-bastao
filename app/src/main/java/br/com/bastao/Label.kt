package br.com.bastao

/**
 * Um brinco como aparece na tela: o que distingue um do outro bem grande, o resto pequeno.
 * As regras são as de inventario/interface/textos.py, no programa do computador.
 */
data class Label(val prefix: String, val number: String, val earTagColor: String = "") {
    /** Numa linha só: "Amarelo 0123". */
    val oneLine: String get() = "$prefix $number".trim()

    companion object {
        /** A partir da chave do brinco: 15 dígitos ou V-COR-NÚMERO. */
        fun ofTag(key: String) = if (key.startsWith("V-")) of(key, "", "") else of("", "", key)

        /** O que se enxerga no animal: o brinco numerado; sem ele, a marca de fogo; sem ela, o chip. */
        fun of(visual: String, brand: String, chip: String): Label {
            val parts = visual.split('-', limit = 3)
            return when {
                parts.size == 3 && parts[0] == "V" -> {
                    val color = parts[1].lowercase().replaceFirstChar { it.uppercase() }
                    Label(color, parts[2], color)
                }
                brand.isNotEmpty() -> Label("Marca de fogo", brand)
                chip.length == 15 -> Label("${chip.take(3)} ${chip.substring(3, 9)}", chip.drop(9))
                else -> Label("", visual.ifEmpty { chip })
            }
        }
    }
}
