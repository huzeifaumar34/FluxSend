package com.fluxsend

import android.content.Context
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.*

private val avatars = listOf("🦊", "🐺", "🐼", "🦁", "🐯", "🐸", "🤖", "👾", "🚀", "⚡", "🐙", "🦄")

private fun randomName() = listOf("Raposa", "Lobo", "Cometa", "Falcão", "Pixel", "Nebula").random() + " " +
    listOf("Neon", "Turbo", "Cósmico", "Veloz", "Lunar").random()

data class Profile(val name: String, val avatar: String) {
    fun save(c: Context) = c.getSharedPreferences("profile", 0).edit()
        .putString("name", name).putString("avatar", avatar).apply()

    companion object {
        fun load(c: Context): Profile? {
            val p = c.getSharedPreferences("profile", 0)
            return Profile(p.getString("name", null) ?: return null, p.getString("avatar", null) ?: avatars[0])
        }
    }
}

@Composable
fun ProfileScreen(current: Profile?, onSave: (Profile) -> Unit) {
    var name by rememberSaveable { mutableStateOf(current?.name ?: randomName()) }
    var avatar by rememberSaveable { mutableStateOf(current?.avatar ?: avatars.random()) }
    Column(
        Modifier.fillMaxSize().background(Color(0xFF070B1F)).safeDrawingPadding()
            .verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Escolha seu avatar", color = Color.White, fontSize = 26.sp)
        avatars.chunked(4).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { item ->
                    Box(
                        Modifier.size(64.dp).clip(CircleShape).background(Color(0xFF10163A))
                            .border(3.dp, if (item == avatar) Color(0xFF00E5FF) else Color.Transparent, CircleShape)
                            .clickable { avatar = item },
                        contentAlignment = Alignment.Center,
                    ) { Text(item, fontSize = 32.sp) }
                }
            }
        }
        OutlinedTextField(name, { name = it.take(24) }, label = { Text("Seu nome") }, singleLine = true)
        TextButton({ name = randomName() }) { Text("Sortear um nome") }
        Button({ onSave(Profile(name.trim().ifEmpty { randomName() }, avatar)) }) { Text("Continuar") }
    }
}
