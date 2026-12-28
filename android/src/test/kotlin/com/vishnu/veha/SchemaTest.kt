package com.vishnu.veha

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import veha.core.PrivateSql
import veha.core.RelaySql
import java.io.File
import java.sql.Connection
import java.sql.DriverManager

/**
 * The core tests run the shared queries on a computer. This proves the phone's tables, as Room
 * creates them, have the same columns, keys and indices, so those results apply to the phone too.
 */
class SchemaTest {
    private fun database(sql: List<String>): Connection = DriverManager.getConnection("jdbc:sqlite::memory:").apply { createStatement().use { s -> sql.forEach(s::execute) } }

    private fun room(name: String): List<String> {
        val entities = JSONObject(File("schemas/com.vishnu.veha.data.$name/1.json").readText()).getJSONObject("database").getJSONArray("entities")
        return (0 until entities.length()).map(entities::getJSONObject).flatMap { e ->
            val indices = e.optJSONArray("indices")
            listOf(e.getString("createSql")) + (0 until (indices?.length() ?: 0)).map { indices!!.getJSONObject(it).getString("createSql") }
        }.map { sql -> sql }.zip(names(entities)).map { (sql, table) -> sql.replace("\${TABLE_NAME}", table) }
    }
    private fun names(entities: org.json.JSONArray) = (0 until entities.length()).map(entities::getJSONObject)
        .flatMap { e -> List(1 + (e.optJSONArray("indices")?.length() ?: 0)) { e.getString("tableName") } }

    private fun Connection.rows(sql: String, vararg columns: String): List<String> = createStatement().use { s ->
        s.executeQuery(sql).use { r -> buildList { while (r.next()) add(columns.joinToString("|") { r.getString(it) ?: "" }) } }
    }
    private fun Connection.shape(): Map<String, Any> = rows("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' ORDER BY name", "name").associateWith { t ->
        listOf(
            rows("PRAGMA table_info($t)", "name", "type", "notnull", "pk"),
            rows("PRAGMA index_list($t)", "name", "unique").filter { it.startsWith("index_") }.sorted().map { it to rows("PRAGMA index_info(${it.substringBefore('|')})", "name") },
            rows("PRAGMA foreign_key_list($t)", "table", "from", "to", "on_delete"),
        )
    }

    @Test fun `relay tables match`() = assertEquals(database(RelaySql.SCHEMA).shape(), database(room("RelayDatabase")).shape())
    @Test fun `private tables match`() = assertEquals(database(PrivateSql.SCHEMA).shape(), database(room("PrivateDatabase")).shape())
}
