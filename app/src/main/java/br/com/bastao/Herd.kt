package br.com.bastao

/** O que é cadastrado no celular tem número negativo, até o computador dar o número dele. */
data class Farm(val id: Long, val name: String) {
    val isLocal get() = id < 0
}

/** Um animal do rebanho, como estava no computador quando o arquivo foi gerado. */
data class Animal(
    val id: Long,
    val chip: String = "",
    /** Chave do brinco numerado no computador: V-COR-NÚMERO. */
    val visual: String = "",
    val brand: String = "",
    val name: String = "",
    val category: String = "",
    val farmId: Long = 0,
    val lot: String = "",
    val paddock: String = "",
    val status: String = IN_HERD,
    /** M, F ou vazio. */
    val sex: String = "",
    val breed: String = "",
    /** 15/03/2025, 03/2025 ou 2025. */
    val birth: String = "",
    /** Quando mudou no computador. */
    val updatedAt: Long = 0,
) {
    val profile get() = Profile(category, sex, birth, breed, brand)

    fun with(p: Profile) = copy(category = p.category, sex = p.sex, birth = p.birth, breed = p.breed, brand = p.brand)

    val label: Label get() = Label.of(visual, brand, chip).let { if (it.number.isEmpty()) Label("Animal nº", "$id") else it }

    /** Do computador ou, com número negativo, cadastrado no celular. */
    val isLocal get() = id < 0

    companion object {
        const val IN_HERD = "rebanho"
    }
}

data class Herd(val farms: List<Farm>, val animals: List<Animal>)
