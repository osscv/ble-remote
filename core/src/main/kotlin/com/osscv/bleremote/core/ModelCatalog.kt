package com.osscv.bleremote.core

import com.osscv.bleremote.core.ModelJob.ANALYSE
import com.osscv.bleremote.core.ModelJob.CREATE
import com.osscv.bleremote.core.ModelJob.TALK
import com.osscv.bleremote.core.ModelJob.UNDERSTAND

/**
 * Phone-ready models from the LiteRT community on Hugging Face, of different makers and
 * for different jobs. Sizes and hashes are the ones published there.
 */
object ModelCatalog {
    private const val HOST = "https://huggingface.co/litert-community/"

    val all: List<ModelOption> = listOf(
        ModelOption(
            id = "qwen3_06b",
            title = "Qwen 3 · 0.6B",
            descriptionEn = "Small and quick, and surprisingly good at understanding what you mean. The best start for most phones.",
            url = HOST + "Qwen3-0.6B/resolve/main/Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm",
            sizeBytes = 343_490_560,
            sha256 = "bf1aba9ce8d963124407353c6aa4cbf72eba78db21ae133de983eac672ce83e0",
            origin = "Alibaba · Apache 2.0",
            memoryGb = 4,
            bestAt = listOf(UNDERSTAND),
            scores = mapOf(UNDERSTAND to TestScore(5, 8), CREATE to TestScore(3, 6), TALK to TestScore(2, 4)),
        ),
        ModelOption(
            id = "qwen3_17b",
            title = "Qwen 3 · 1.7B",
            descriptionEn = "The best all-rounder in our test: understands almost everything and builds sensible programs. A little slower.",
            url = HOST + "Qwen3-1.7B/resolve/main/Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm",
            sizeBytes = 977_184_032,
            sha256 = "2a72330b504a6596d53a2c00923c57173b10f1b83e6a541213ffec08d1fc5de8",
            origin = "Alibaba · Apache 2.0",
            memoryGb = 6,
            bestAt = listOf(CREATE, UNDERSTAND),
            scores = mapOf(UNDERSTAND to TestScore(7, 8), CREATE to TestScore(4, 6), TALK to TestScore(2, 4)),
        ),
        ModelOption(
            id = "minicpm5_1b",
            title = "MiniCPM 5 · 1B",
            descriptionEn = "Quick for its size and fine for talking. It misunderstands requests more often than Qwen 3.",
            url = HOST + "MiniCPM5-1B/resolve/main/minicpm_wi4b32_wi8_afp32.litertlm",
            sizeBytes = 792_619_648,
            sha256 = "ee1b70697ef583c46d26df5772055946d4ca2a9a80b059149bb51f4ab9646863",
            origin = "OpenBMB · Apache 2.0",
            memoryGb = 6,
            bestAt = listOf(TALK),
            scores = mapOf(UNDERSTAND to TestScore(2, 8), CREATE to TestScore(3, 6), TALK to TestScore(2, 4)),
        ),
        ModelOption(
            id = "deepseek_r1_15b",
            title = "DeepSeek R1 · 1.5B",
            descriptionEn = "Thinks before it answers, so it is slow: a minute or more. For looking at your records; in our test it was weak at quick requests.",
            url = HOST + "DeepSeek-R1-Distill-Qwen-1.5B/resolve/main/DeepSeek-R1-Distill-Qwen-1.5B_multi-prefill-seq_q8_ekv4096.litertlm",
            sizeBytes = 1_833_451_520,
            sha256 = "69b35f01759eed765641ab4af589bbe98131fd2825662a086d9037409b8c1295",
            origin = "DeepSeek · MIT",
            memoryGb = 6,
            bestAt = listOf(ANALYSE),
            scores = mapOf(UNDERSTAND to TestScore(2, 8), CREATE to TestScore(3, 6)),
            thinks = true,
        ),
        ModelOption(
            id = "gemma4_e2b",
            title = "Gemma 4 · E2B",
            descriptionEn = "The largest one, for phones with 8 GB or more: talks naturally and handles every job. Not measured; it did not fit our test machine.",
            url = HOST + "gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm",
            sizeBytes = 2_481_831_936,
            sha256 = "3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415",
            origin = "Google · Apache 2.0",
            memoryGb = 8,
            bestAt = listOf(TALK, CREATE, UNDERSTAND, ANALYSE),
        ),
        ModelOption(
            id = "qwen25_15b",
            title = "Qwen 2.5 · 1.5B",
            descriptionEn = "The best program maker in our test. Less good at leading a conversation.",
            url = HOST + "Qwen2.5-1.5B-Instruct/resolve/main/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv1280.task",
            sizeBytes = 1_597_913_616,
            sha256 = "8d867a7c93a6acf2892f08e0174e2f6f351ad256b7e3cfb6d6cd9c89794b42e0",
            origin = "Alibaba · Apache 2.0",
            memoryGb = 6,
            bestAt = listOf(CREATE),
            scores = mapOf(UNDERSTAND to TestScore(4, 8), CREATE to TestScore(5, 6), TALK to TestScore(0, 4)),
        ),
        ModelOption(
            id = "qwen25_05b",
            title = "Qwen 2.5 · 0.5B",
            descriptionEn = "For older and 32-bit phones. Understands simple requests; not measured in our test.",
            url = HOST + "Qwen2.5-0.5B-Instruct/resolve/main/Qwen2.5-0.5B-Instruct_multi-prefill-seq_q8_ekv1280.task",
            sizeBytes = 546_660_344,
            sha256 = "e608953f169aeb1bd7b9155fec2559825e08453fc209b84eda3a781ed0452fd2",
            origin = "Alibaba · Apache 2.0",
            memoryGb = 4,
            bestAt = listOf(UNDERSTAND),
        ),
        ModelOption(
            id = "gemma3_1b",
            title = "Gemma 3 · 1B",
            descriptionEn = "Friendly talker for older and 32-bit phones; not measured in our test. Needs a free Hugging Face account.",
            url = HOST + "Gemma3-1B-IT/resolve/main/gemma3-1b-it-int4.task",
            sizeBytes = 554_661_243,
            sha256 = "e3d981c01aeaaac69a84ffa0d4be13281b3176731063f1bea1c9fe6887bd9dee",
            origin = "Google · Gemma licence",
            memoryGb = 4,
            bestAt = listOf(TALK),
            needsToken = true,
        ),
        ModelOption(
            id = "phi4_mini",
            title = "Phi 4 mini · 3.8B",
            descriptionEn = "Large and thorough, for phones with a lot of memory; not measured in our test.",
            url = HOST + "Phi-4-mini-instruct/resolve/main/Phi-4-mini-instruct_multi-prefill-seq_q8_ekv4096.task",
            sizeBytes = 3_910_050_199,
            sha256 = "88665a75f6a0b5083ce65255139212ff6da705d5f682edbbd109eae784b2173c",
            origin = "Microsoft · MIT",
            memoryGb = 12,
            bestAt = listOf(ANALYSE, CREATE),
        ),
    )

    fun byId(id: String?): ModelOption? = all.firstOrNull { it.id == id }

    /** What this phone can run. */
    fun forPhone(is64Bit: Boolean): List<ModelOption> = all.filter { is64Bit || !it.format.only64Bit }
}
