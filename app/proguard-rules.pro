# jaudiotagger: 리플렉션으로 포맷별 클래스를 로드하고, 데스크톱 전용 API(java.awt, javax.imageio)를 참조함
-keep class org.jaudiotagger.** { *; }
-dontwarn org.jaudiotagger.**
-dontwarn java.awt.**
-dontwarn javax.imageio.**
-dontwarn javax.swing.**
-dontwarn java.beans.**
