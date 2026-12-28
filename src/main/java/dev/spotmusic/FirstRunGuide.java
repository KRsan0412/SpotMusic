package dev.spotmusic;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.CommandSender;

final class FirstRunGuide {
    private static final String DOWNLOAD = "https://tailscale.com/download";

    private FirstRunGuide() {}

    static Component invitation() {
        return action("[SpotMusic 시작 가이드]", ClickEvent.runCommand("/lyrics first"),
            "클릭하여 Tailscale 설치부터 도우미 연결까지 보기")
            .append(Component.text(" · /lyrics first", NamedTextColor.GRAY));
    }

    static void send(CommandSender sender, int port, boolean windowsServer) {
        sender.sendMessage(Component.text("SpotMusic 시작 가이드 · 다른 기기의 도우미 연결", NamedTextColor.LIGHT_PURPLE));

        sender.sendMessage(step("1. Paper 서버 PC에 Tailscale을 설치하고 로그인하세요."));
        sender.sendMessage(action("[Tailscale 다운로드]", ClickEvent.openUrl(DOWNLOAD), "클릭하여 다운로드 페이지 열기")
            .append(Component.space())
            .append(action(DOWNLOAD, ClickEvent.openUrl(DOWNLOAD), "클릭하여 다운로드 페이지 열기")));

        String funnel = "tailscale funnel --bg --https=8443 http://127.0.0.1:" + port;
        String terminal = windowsServer ? "관리자 PowerShell" : "서버 터미널";
        sender.sendMessage(step("2. 서버의 " + terminal + "에서 다음 명령을 실행하세요. 최초 실행 시 브라우저에서 Funnel 활성화를 승인하세요."));
        sender.sendMessage(action(funnel, ClickEvent.copyToClipboard(funnel), "클릭하여 Funnel 명령 복사"));

        String yaml = "playback-bridge:\n  enabled: true\n  port: " + port + "\n  public-url: 'tailscale'";
        sender.sendMessage(step("3. plugins/SpotMusic/config.yml의 playback-bridge 항목을 저장한 뒤 ")
            .append(action("[/lyrics reload]", ClickEvent.runCommand("/lyrics reload"), "클릭하여 설정 다시 불러오기"))
            .append(step("를 실행하세요. 서버 콘솔에서는 lyrics reload를 입력하세요.")));
        sender.sendMessage(step("enabled: true · port: " + port + " · public-url: 'tailscale' ")
            .append(action("[YAML 복사]", ClickEvent.copyToClipboard(yaml), yaml)));

        sender.sendMessage(step("4. 음악을 듣는 기기에서 SpotMusic Windows 또는 Android 도우미를 여세요. Minecraft에서 ")
            .append(action("[/lyrics link]", ClickEvent.runCommand("/lyrics link"), "클릭하여 연결 코드 받기"))
            .append(step("를 실행한 뒤, 받은 코드를 3분 안에 도우미에 붙여 넣으세요.")));
        sender.sendMessage(step("Bedrock 휴대전화에서는 ")
            .append(action("[/lyrics android]", ClickEvent.runCommand("/lyrics android"), "클릭하여 Android 공유 링크 받기"))
            .append(step("로 받은 링크를 먼저 열고 숫자 코드로 연결할 수 있습니다.")));
        sender.sendMessage(Component.text("Paper와 도우미가 같은 PC라면 기본 설정에서 4단계부터 진행할 수 있습니다.",
            NamedTextColor.GRAY));
    }

    private static Component action(String label, ClickEvent click, String hover) {
        return Component.text(label, NamedTextColor.LIGHT_PURPLE)
            .clickEvent(click).hoverEvent(Component.text(hover, NamedTextColor.GRAY));
    }

    private static Component step(String text) {
        return Component.text(text, NamedTextColor.WHITE);
    }
}
