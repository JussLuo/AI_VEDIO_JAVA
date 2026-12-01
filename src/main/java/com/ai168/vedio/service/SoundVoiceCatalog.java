package com.ai168.vedio.service;

import java.util.List;
import java.util.Map;

/** 公开官方角色音色目录，不包含任何密钥。 */
public final class SoundVoiceCatalog {
    private static final List<String> IDS = List.of(
            "Wise_Woman", "Friendly_Person", "Inspirational_girl", "Deep_Voice_Man",
            "Calm_Woman", "Casual_Guy", "Lively_Girl", "Patient_Man", "Young_Knight",
            "Determined_Man", "Lovely_Girl", "Decent_Boy", "Imposing_Manner",
            "Elegant_Man", "Abbess", "Sweet_Girl_2", "Exuberant_Girl");

    private SoundVoiceCatalog() {
    }

    public static List<String> voiceIds() {
        return IDS;
    }

    public static List<Map<String, String>> voices() {
        List<String> labels = List.of(
                "智慧女声", "友好声线", "励志少女", "低沉男声", "平静女声", "随性男声",
                "活泼女孩", "耐心男声", "年轻骑士", "坚定男声", "可爱女孩", "正直少年",
                "威严男声", "优雅男声", "女长老", "甜美女孩", "热情女孩");
        return java.util.stream.IntStream.range(0, IDS.size())
                .mapToObj(index -> Map.of("voiceId", IDS.get(index), "label", labels.get(index)))
                .toList();
    }
}
