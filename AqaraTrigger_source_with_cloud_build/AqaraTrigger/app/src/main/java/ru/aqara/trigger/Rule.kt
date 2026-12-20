package ru.aqara.trigger

data class Rule(val phrase: String, val audioUri: String, val repeat: Boolean = false)
