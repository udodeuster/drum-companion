package com.udodeuster.drumcompanion.android

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

internal class GrooveLibraryException(message: String, cause: Throwable) : IOException(message, cause)

internal class GrooveLibrary(private val file: File) {
    companion object {
        fun forApp(context: Context): GrooveLibrary = GrooveLibrary(File(context.filesDir, "grooves.json"))
    }

    @Synchronized
    fun list(): List<SavedGroove> {
        val path = file.toPath()
        if (Files.notExists(path)) {
            val parent = requireNotNull(file.absoluteFile.parentFile) { "Library file must have a parent." }
            if (parent.exists() && !parent.isDirectory) {
                throw GrooveLibraryException("Unable to read groove library.", IOException("Parent is not a directory."))
            }
            return emptyList()
        }
        try {
            val input = file.readText(Charsets.UTF_8)
            val tokener = JSONTokener(input)
            val document = tokener.nextValue() as? JSONObject
                ?: throw IllegalArgumentException("Library must be a JSON object.")
            require(tokener.nextClean() == '\u0000') { "Unexpected data after library." }
            require(document.keysSet() == setOf("version", "grooves")) { "Invalid library fields." }
            require(document.get("version") == 1) { "Unsupported library version." }
            val items = document.get("grooves") as? JSONArray
                ?: throw IllegalArgumentException("Grooves must be an array.")
            val grooves = (0 until items.length()).map { index ->
                parseGroove(items.get(index) as? JSONObject
                    ?: throw IllegalArgumentException("Groove must be an object."))
            }
            require(grooves.map { it.id }.toSet().size == grooves.size) { "Duplicate groove id." }
            for (index in grooves.indices) {
                require(grooves.take(index).none { it.name.equals(grooves[index].name, ignoreCase = true) }) {
                    "Duplicate groove name."
                }
            }
            return grooves
        } catch (exception: IOException) {
            throw GrooveLibraryException("Unable to read groove library.", exception)
        } catch (exception: JSONException) {
            throw GrooveLibraryException("Invalid groove library: ${exception.message}", exception)
        } catch (exception: IllegalArgumentException) {
            throw GrooveLibraryException("Invalid groove library: ${exception.message}", exception)
        }
    }

    @Synchronized
    fun save(groove: SavedGroove): List<SavedGroove> {
        val grooves = list().toMutableList()
        require(grooves.none { it.id != groove.id && it.name.equals(groove.name, ignoreCase = true) }) {
            "A groove named '${groove.name}' already exists."
        }
        val index = grooves.indexOfFirst { it.id == groove.id }
        if (index >= 0) grooves[index] = groove else grooves.add(groove)
        write(grooves)
        return grooves.toList()
    }

    @Synchronized
    fun delete(id: String): List<SavedGroove> {
        val grooves = list().toMutableList()
        require(grooves.removeAll { it.id == id }) { "The saved groove does not exist." }
        write(grooves)
        return grooves.toList()
    }

    private fun write(grooves: List<SavedGroove>) {
        val document = JSONObject()
            .put("version", 1)
            .put("grooves", JSONArray().apply {
                grooves.forEach { groove ->
                    val tracks = JSONObject()
                    val levels = JSONObject()
                    for (instrument in DrumInstrument.entries) {
                        tracks.put(instrument.key, JSONArray(groove.tracks.getValue(instrument)))
                        levels.put(instrument.key, groove.levels.getValue(instrument).toDouble())
                    }
                    put(JSONObject()
                        .put("id", groove.id)
                        .put("name", groove.name)
                        .put("time_signature", groove.meter.label)
                        .put("tracks", tracks)
                        .put("levels", levels))
                }
            })
        val parent = requireNotNull(file.absoluteFile.parentFile) { "Library file must have a parent." }.toPath()
        try {
            Files.createDirectories(parent)
            val temp = Files.createTempFile(parent, ".grooves-", ".tmp")
            try {
                FileOutputStream(temp.toFile()).use { output ->
                    output.write(document.toString().toByteArray(Charsets.UTF_8))
                    output.fd.sync()
                }
                Files.move(temp, file.absoluteFile.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                Files.deleteIfExists(temp)
            }
        } catch (exception: IOException) {
            throw GrooveLibraryException("Unable to save groove library.", exception)
        }
    }

    private fun parseGroove(item: JSONObject): SavedGroove {
        require(item.keysSet() == setOf("id", "name", "time_signature", "tracks", "levels")) {
            "Invalid groove fields."
        }
        val id = item.get("id") as? String ?: throw IllegalArgumentException("Invalid groove id.")
        val name = item.get("name") as? String ?: throw IllegalArgumentException("Invalid groove name.")
        val signature = item.get("time_signature") as? String
            ?: throw IllegalArgumentException("Invalid time signature.")
        val meter = GrooveMeter.entries.find { it.label == signature }
            ?: throw IllegalArgumentException("Unsupported time signature.")
        val tracks = item.get("tracks") as? JSONObject ?: throw IllegalArgumentException("Invalid tracks.")
        val levels = item.get("levels") as? JSONObject ?: throw IllegalArgumentException("Invalid levels.")
        val keys = DrumInstrument.entries.map { it.key }.toSet()
        require(tracks.keysSet() == keys && levels.keysSet() == keys) { "Invalid track or level names." }
        return SavedGroove(
            id = id,
            name = name,
            meter = meter,
            tracks = DrumInstrument.entries.associateWith { instrument ->
                val steps = tracks.get(instrument.key) as? JSONArray
                    ?: throw IllegalArgumentException("Invalid ${instrument.key} steps.")
                (0 until steps.length()).map { index ->
                    steps.get(index) as? Boolean
                        ?: throw IllegalArgumentException("Track steps must be booleans.")
                }
            },
            levels = DrumInstrument.entries.associateWith { instrument ->
                val value = levels.get(instrument.key) as? Number
                    ?: throw IllegalArgumentException("Track levels must be numbers.")
                val level = value.toDouble()
                require(level.isFinite() && level in 0.0..1.0) { "Track levels must be between 0 and 1." }
                level.toFloat()
            },
        )
    }

    private fun JSONObject.keysSet(): Set<String> = keys().asSequence().toSet()
}
