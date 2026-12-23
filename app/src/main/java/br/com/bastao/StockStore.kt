package br.com.bastao

/**
 * O estoque de brincos e as sessões de Entrada, Saída e Conferência.
 *
 * A tabela stock_tag é a cópia do computador e só muda quando chega um arquivo dele. O que foi feito no
 * celular fica nas leituras e vale por cima da cópia até o computador confirmar que recebeu. Por isso,
 * apagar uma leitura já desfaz o efeito dela.
 */
class StockStore(private val helper: Database) {

    // --- brincos

    val isKnown: Boolean get() = helper.query("SELECT 1 FROM stock_tag LIMIT 1") { true }.isNotEmpty()

    fun tag(key: String): StockTag? = tags("WHERE t.tag = ?", key).firstOrNull()

    fun tags(): List<StockTag> = tags("ORDER BY length(t.tag) = 15 DESC, t.tag")

    /** Brincos em estoque que ainda não foram lidos na sessão. */
    fun missing(sessionId: Long): List<StockTag> {
        val read = readings(sessionId).mapTo(HashSet()) { it.key }
        return tags().filter { it.status == TagStatus.IN_STOCK && it.key !in read }
    }

    private fun tags(tail: String, vararg args: Any): List<StockTag> = helper.query(
        """
        WITH pending AS (
            SELECT r.tag, r.new_status, r.lot, r.place, MAX(r.id) FROM session_reading r
            JOIN session x ON x.id = r.session_id
            WHERE x.received = 0 AND r.new_status <> '' GROUP BY r.tag
        )
        SELECT t.tag, COALESCE(p.new_status, s.status), COALESCE(NULLIF(p.lot, ''), s.lot, ''),
            COALESCE(NULLIF(i.visual_number, ''), s.visual_number, ''),
            COALESCE(NULLIF(i.description, ''), s.description, ''),
            COALESCE(NULLIF(i.place, ''), NULLIF(p.place, ''), s.place, ''),
            COALESCE(NULLIF(i.note, ''), s.note, ''), COALESCE(i.updated_at, s.updated_at, 0)
        FROM (SELECT tag FROM stock_tag UNION SELECT tag FROM pending) t
        LEFT JOIN stock_tag s ON s.tag = t.tag
        LEFT JOIN pending p ON p.tag = t.tag
        LEFT JOIN tag_info i ON i.number = t.tag
        $tail
        """, *args
    ) {
        StockTag(
            it.getString(0), it.getString(1), it.getString(2),
            TagInfo(it.getString(3), it.getString(4), it.getString(5), it.getString(6), it.getLong(7))
        )
    }

    /** As informações escritas no celular para um brinco que talvez ainda não esteja no estoque. */
    fun info(key: String): TagInfo = tag(key)?.info ?: edit(key)?.let { TagInfo.of(it.changed, it.changedAt) } ?: TagInfo()

    /** As de todos os brincos. Para uma lista, em vez de [info] em cada linha. */
    fun infos(): Map<String, TagInfo> =
        edits().associate { (key, edit) -> key to TagInfo.of(edit.changed, edit.changedAt) } + tags().associate { it.key to it.info }

    /** Guarda só o que mudou em relação a [shown], que é o que estava na ficha. */
    fun saveInfo(key: String, shown: TagInfo, typed: TagInfo, now: Long) {
        if (typed.values == shown.values) return
        val edit = (edit(key) ?: Edit.none(TagInfo.FIELDS)).next(shown.values, typed.values, now)
        if (edit == null) {
            helper.writableDatabase.delete("tag_info", "number = ?", arrayOf(key))
            return
        }
        val info = TagInfo.of(edit.changed, now)
        helper.writableDatabase.insertWithOnConflict(
            "tag_info", null, values(
                "number" to key, "visual_number" to info.visualNumber, "description" to info.description,
                "place" to info.place, "note" to info.note, "updated_at" to now,
                "edit_key" to edit.key, "before" to Edit.pack(edit.before)
            ), android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    /** Tudo o que foi escrito no celular e o computador ainda não confirmou. */
    fun edits(): List<Pair<String, Edit>> = edits("ORDER BY updated_at")

    private fun edit(key: String): Edit? = edits("WHERE number = ?", key).firstOrNull()?.second

    private fun edits(tail: String, vararg args: Any) = helper.query(
        "SELECT number, visual_number, description, place, note, updated_at, edit_key, before FROM tag_info $tail", *args
    ) {
        it.getString(0) to Edit(it.getString(6), List(4) { i -> it.getString(1 + i) }, Edit.unpack(it.getString(7)), it.getLong(5))
    }

    /** Lotes e locais já usados, para sugerir. */
    fun lots(): List<String> = tags().map { it.lot }.filter { it.isNotEmpty() }.distinct().sorted()
    fun places(): List<String> = tags().map { it.info.place }.filter { it.isNotEmpty() }.distinct().sorted()

    /** Troca a cópia do estoque pela do arquivo e marca o que o computador já recebeu. */
    fun replaceStock(file: ComputerFile) = helper.transaction { db ->
        db.delete("stock_tag", null, null)
        for (t in file.tags) {
            db.insertOrThrow(
                "stock_tag", null, values(
                    "tag" to t.key, "visual_number" to t.info.visualNumber, "description" to t.info.description,
                    "lot" to t.lot, "place" to t.info.place, "note" to t.info.note, "status" to t.status,
                    "updated_at" to t.info.updatedAt
                )
            )
        }
        // O computador restaurado de um backup antigo pode ter deixado de ter uma sessão: ela volta a valer.
        for (s in sessions("finished_at IS NOT NULL")) {
            val received = (s.mode.key to s.startedAt.toSeconds()) in file.receivedSessions
            db.update("session", values("received" to received), "id = ?", arrayOf(s.id.toString()))
        }
        for (key in file.receivedEdits) db.delete("tag_info", "edit_key = ?", arrayOf(key))
    }

    // --- sessões

    fun openSession(mode: Mode): Session? = sessions("finished_at IS NULL AND mode = ?", mode.key).firstOrNull()

    fun openSessions(): List<Session> = sessions("finished_at IS NULL")

    /** A mais recente primeiro. */
    fun finishedSessions(mode: Mode): List<Session> = sessions("finished_at IS NOT NULL AND mode = ?", mode.key)

    /** As que o computador ainda não confirmou, na ordem em que foram feitas. */
    fun sessionsToSend(): List<Session> = sessions("finished_at IS NOT NULL AND received = 0").reversed()

    private fun sessions(where: String, vararg args: Any): List<Session> {
        val effects = StockResult.entries.filter { it.hasEffect }.joinToString { "'${it.key}'" }
        return helper.query(
            "SELECT s.id, s.mode, s.name, s.started_at, s.finished_at, s.sent, s.received, " +
                "(SELECT COUNT(*) FROM session_reading r WHERE r.session_id = s.id AND r.result IN ($effects)), " +
                "(SELECT COUNT(*) FROM session_reading r WHERE r.session_id = s.id) " +
                "FROM session s WHERE $where ORDER BY s.id DESC", *args
        ) { c ->
            Session(
                c.getLong(0), Mode.entries.first { it.key == c.getString(1) }, c.getString(2), c.getLong(3),
                if (c.isNull(4)) null else c.getLong(4), c.getInt(5) != 0, c.getInt(6) != 0, c.getInt(7), c.getInt(8)
            )
        }
    }

    /**
     * Grava uma leitura na sessão aberta do modo, abrindo uma se for preciso. Devolve nulo se o brinco já
     * tinha sido lido nela. [onAnimal]: o brinco é de um animal do rebanho.
     */
    fun record(mode: Mode, key: String, onAnimal: Boolean, now: Long, lot: String = "", place: String = "",
               reason: String = "", chipType: String = "", rawLine: String = ""): Reading? {
        val session = openSession(mode)
        if (session != null && readings(session.id, "AND tag = ?", key).isNotEmpty()) return null
        val status = if (onAnimal) TagStatus.ON_ANIMAL else tag(key)?.status
        val result = StockResult.evaluate(mode, status, isKnown)
        val newStatus = when {
            !result.hasEffect || mode == Mode.CHECK -> ""
            mode == Mode.ENTRY -> TagStatus.IN_STOCK
            else -> reason
        }
        var reading: Reading? = null
        helper.transaction { db ->
            val sessionId = session?.id
                ?: db.insertOrThrow("session", null, values("mode" to mode.key, "name" to "", "started_at" to now))
            val id = db.insertOrThrow(
                "session_reading", null, values(
                    "session_id" to sessionId, "tag" to key, "read_at" to now, "result" to result.key,
                    "new_status" to newStatus, "lot" to lot, "place" to place, "reason" to reason,
                    "chip_type" to chipType, "raw_line" to rawLine
                )
            )
            reading = Reading(id, key, now, result, lot, place, reason, chipType, rawLine)
        }
        return reading
    }

    /** A leitura mais recente primeiro. */
    fun readings(sessionId: Long): List<Reading> = readings(sessionId, "")

    private fun readings(sessionId: Long, filter: String, vararg args: Any) = helper.query(
        "SELECT id, tag, read_at, result, lot, place, reason, chip_type, raw_line FROM session_reading " +
            "WHERE session_id = ? $filter ORDER BY id DESC", sessionId, *args
    ) {
        Reading(
            it.getLong(0), it.getString(1), it.getLong(2), StockResult.of(it.getString(3)), it.getString(4),
            it.getString(5), it.getString(6), it.getString(7), it.getString(8)
        )
    }

    /** Apaga a leitura e, se era a única, a sessão. */
    fun deleteReading(id: Long) = helper.transaction { db ->
        db.delete("session_reading", "id = ?", arrayOf(id.toString()))
        db.execSQL("DELETE FROM session WHERE id NOT IN (SELECT session_id FROM session_reading)")
    }

    fun finish(session: Session, now: Long) = change(session, "finished_at" to now)

    /** Continua uma sessão finalizada sem querer. Só vale enquanto ela não saiu num arquivo. */
    fun reopen(session: Session) {
        check(!session.sent && openSession(session.mode) == null)
        change(session, "finished_at" to null)
    }

    fun markSent(sessions: List<Session>) = sessions.forEach { change(it, "sent" to true) }

    private fun change(session: Session, value: Pair<String, Any?>) {
        helper.writableDatabase.update("session", values(value), "id = ?", arrayOf(session.id.toString()))
    }

    fun deleteSession(id: Long) {
        helper.writableDatabase.delete("session", "id = ?", arrayOf(id.toString()))
    }
}
