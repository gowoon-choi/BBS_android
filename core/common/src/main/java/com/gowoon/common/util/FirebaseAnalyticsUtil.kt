package com.gowoon.common.util

import android.os.Bundle
import com.google.firebase.Firebase
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.analytics.analytics
import io.github.aakira.napier.Napier

object FirebaseAnalyticsUtil {
    // Application 단계(MainActivity의 initialize 전)에서 보내는 이벤트도 있어서 처음 쓸 때 가져온다.
    private val firebaseAnalytics: FirebaseAnalytics by lazy { Firebase.analytics }

    fun initialize() {
        Napier.d("gowoon firebase initialized")
        firebaseAnalytics
    }

    /** 사용자 단위로 마지막 값이 남는 속성(예: 기기의 AI 지원 상태) */
    fun setUserProperty(name: String, value: String?) {
        Napier.d("gowoon firebase set user property $name=$value")
        firebaseAnalytics.setUserProperty(name, value)
    }

    fun sendEvent(
        trigger: EventTrigger,
        eventName: String,
        params: Bundle? = null
    ) {
        Napier.d("gowoon firebase send event $trigger, $eventName, $params")
        firebaseAnalytics.logEvent("${trigger.prefix}_${eventName}", params)
    }

    fun sendEvent(
        trigger: EventTrigger,
        eventName: String,
        vararg params: Pair<String, String>
    ) {
        val bundle = Bundle().apply {
            params.forEach {
                putString(it.first, it.second)
            }
        }
        sendEvent(trigger, eventName, bundle)
    }

    /** [numbers]는 GA 맞춤 측정항목으로 집계할 수 있도록 Long으로 보낸다. */
    fun sendEvent(
        trigger: EventTrigger,
        eventName: String,
        params: List<Pair<String, String>>,
        numbers: List<Pair<String, Long>> = emptyList()
    ) {
        val bundle = Bundle().apply {
            params.forEach {
                putString(it.first, it.second)
            }
            numbers.forEach {
                putLong(it.first, it.second)
            }
        }
        sendEvent(trigger, eventName, bundle)
    }

    fun sendScreenView(screenName: String, vararg params: Pair<String, String>) {
        val bundle = Bundle().apply {
            putString(FirebaseAnalytics.Param.SCREEN_NAME, screenName)
            putString(FirebaseAnalytics.Param.SCREEN_CLASS, screenName)
            params.forEach {
                putString(it.first, it.second)
            }
        }
        firebaseAnalytics.logEvent(FirebaseAnalytics.Event.SCREEN_VIEW, bundle)
    }

    enum class EventTrigger(val prefix: String) {
        OPEN("open"),
        CLICK("click"),
        VIEW("view"),
        IMPRESSION("impression"),
        SUBMIT("submit"),
        RECEIVE("receive")
    }
}