package app.ringawake.ring

/** `screen`: where it is changed, if the app can open it. */
data class GuideStep(val text: String, val screen: Screen? = null)

/**
 * What to touch on each brand so that the system does not stop the app. Menus in Spanish, as each one names them.
 * `strict`: without these steps, that brand stops the apps it does not know.
 */
data class Guide(val brand: String, val steps: List<GuideStep>, val strict: Boolean = false)

object DeviceGuide {
    fun isXiaomi(manufacturer: String) = manufacturer.lowercase().let { m -> listOf("xiaomi", "redmi", "poco").any { it in m } }

    fun of(manufacturer: String, app: String): Guide {
        val name = manufacturer.trim()
        val m = name.lowercase()
        fun has(vararg brands: String) = brands.any { it in m }
        fun steps(vararg texts: String) = texts.map { GuideStep(it, Screen.APP) }
        return when {
            isXiaomi(m) -> xiaomi(app)
            has("samsung") -> Guide(
                "Samsung",
                steps(
                    "Ajustes → Batería → Límites de uso en segundo plano → «Apps que nunca se suspenden»: agrega $app.",
                    "Revisa que $app no esté en «Apps en suspensión profunda».",
                ),
            )
            has("motorola", "lenovo") -> Guide("Motorola", steps("Ajustes → Batería → Uso de la batería por app → $app: elige «Sin restricciones»."))
            has("honor", "huawei") -> Guide(
                "Honor / Huawei",
                steps(
                    "Ajustes → Batería → Inicio de aplicaciones → $app: desactiva «Administrar automáticamente» y activa las tres opciones " +
                        "(inicio automático, inicio secundario y ejecución en segundo plano).",
                ),
                strict = true,
            )
            has("oppo", "realme", "oneplus") -> Guide(
                "Oppo / Realme / OnePlus",
                steps("Ajustes → Apps → $app → Uso de la batería: activa «Permitir actividad en segundo plano» y «Permitir inicio automático»."),
                strict = true,
            )
            has("vivo") -> Guide(
                "Vivo",
                steps(
                    "Ajustes → Batería → Consumo en segundo plano → $app: permítelo.",
                    "Ajustes → Apps → Permisos → Inicio automático: activa $app.",
                ),
                strict = true,
            )
            // The brand of Infinix and itel is the same company, and the manager of auto-start changes its name with the model.
            has("tecno", "infinix", "itel") -> Guide(
                "Tecno e Infinix",
                steps(
                    "Phone Master (en Infinix puede llamarse XManager) → Caja de herramientas → Gestión de inicio automático: activa $app. " +
                        "Sin eso, puede que no suene después de reiniciar o de cerrar la app.",
                    "Ajustes → Batería (o Battery Lab) → Ahorro de batería: desactiva la gestión de ahorro para $app.",
                    "Ajustes → Apps → $app → Batería: elige «Sin restricciones».",
                ) + listOf(
                    GuideStep("Si la batería tiene un modo nocturno o de sueño, apágalo: puede poner el modo avión de noche, y entonces nadie podría despertarte."),
                    GuideStep("En Recientes, toca el candado de $app para que no se cierre al limpiar."),
                ),
                strict = true,
            )
            has("google") -> Guide("Pixel", steps("Ajustes → Apps → $app → Uso de batería de la app → «Permitir uso en segundo plano»: actívalo, tócalo y elige «Sin restricciones»."))
            else -> Guide(name.replaceFirstChar { it.uppercase() }.ifBlank { "Tu celular" }, steps("Ajustes → Apps → $app → Batería: elige «Sin restricciones»."))
        }
    }

    /** Names vary between MIUI and HyperOS: that is why each step says what it is for. */
    private fun xiaomi(app: String) = Guide(
        "Xiaomi, Redmi y POCO",
        listOf(
            GuideStep(
                "Inicio automático: actívalo para $app. Sin él, puede que no suene después de reiniciar o de cerrar la app. " +
                    "También está en Ajustes → Apps → Permisos → Inicio automático.",
                Screen.AUTOSTART,
            ),
            GuideStep("Ahorro de batería: elige «Sin restricciones». Está en Ajustes → Apps → Administrar apps → $app → Ahorro de batería.", Screen.XIAOMI_BATTERY),
            GuideStep(
                "Otros permisos → «Mostrar en pantalla de bloqueo»: permítelo. Sin él, suena pero no aparece la pantalla para apagarla.",
                Screen.XIAOMI_PERMISSIONS,
            ),
            GuideStep(
                "Otros permisos → «Abrir ventanas nuevas mientras se ejecuta en segundo plano» (o «Mostrar ventanas emergentes…»): permítelo, por lo mismo.",
                Screen.XIAOMI_PERMISSIONS,
            ),
            GuideStep("En la pantalla de la app, apaga «Pausar actividad de la app si no se usa».", Screen.APP),
            GuideStep("Notificaciones: activa las de la pantalla de bloqueo y las flotantes.", Screen.NOTIFICATIONS),
            GuideStep("En Recientes, mantén presionada $app y toca el candado, para que «Limpiar» no la cierre."),
            GuideStep("Reinicia el celular, desbloquéalo, espera 10 minutos y vuelve aquí: el diagnóstico dirá si $app pudo arrancar sola."),
            GuideStep("Después de cada actualización del sistema, repasa esta lista: a veces la reinicia."),
        ),
        strict = true,
    )
}
