<template>
  <svg
    v-if="mode === 'search'"
    class="empty-sketch"
    viewBox="0 0 108 80"
    width="100"
    fill="none"
    aria-hidden="true"
  >
    <rect x="11" y="10" width="72" height="52" rx="10" fill="var(--picked)" transform="rotate(-8 47 36)" />
    <g stroke="currentColor" stroke-width="1.6" stroke-linecap="round">
      <rect x="20" y="13" width="72" height="53" rx="10" fill="var(--paper)" stroke-opacity=".32" />
      <path d="M20 27h72M30 20h2m4 0h2M31 40h19M31 49h11" opacity=".4" />
      <g stroke="var(--action)" stroke-width="2.8">
        <circle cx="71" cy="49" r="13" fill="var(--picked)" />
        <path d="m81 59 12 12" />
      </g>
    </g>
  </svg>
  <svg v-else viewBox="0 0 640 480" class="illustration" aria-hidden="true" fill="none">
    <!-- Quiet Light：浅灰画布上的抽象浏览器窗口，单色线框 + 一点蓝 -->
    <circle cx="320" cy="236" r="204" fill="var(--action-soft)" />
    <circle cx="320" cy="236" r="238" stroke="var(--line)" stroke-width="1.2" />

    <g class="browser">
      <rect x="64" y="54" width="512" height="360" rx="26" fill="var(--paper)" stroke="var(--line-strong)" stroke-width="1.2" />

      <!-- 标题栏 -->
      <path d="M64 98h512" stroke="var(--line)" stroke-width="1.2" />
      <g fill="var(--line-strong)">
        <circle cx="90" cy="76" r="5" />
        <circle cx="108" cy="76" r="5" />
        <circle cx="126" cy="76" r="5" />
      </g>
      <rect x="148" y="66" width="204" height="20" rx="10" fill="var(--soft)" />
      <rect x="160" y="73.5" width="6" height="7" rx="2" fill="var(--dim)" opacity=".7" />
      <rect x="172" y="74.5" width="86" height="5" rx="2.5" fill="var(--line-strong)" />
      <circle cx="530" cy="76" r="2.2" fill="var(--line-strong)" />
      <circle cx="540" cy="76" r="2.2" fill="var(--line-strong)" />
      <circle cx="551" cy="76" r="2.6" fill="var(--line-strong)" />

      <!-- 左侧栏 -->
      <path d="M64 98h88v316H90a26 26 0 0 1-26-26Z" fill="var(--soft)" />
      <path d="M152 98v316" stroke="var(--line)" stroke-width="1.2" />
      <rect x="82" y="122" width="34" height="5" rx="2.5" fill="var(--dim)" opacity=".55" />
      <rect x="78" y="142" width="62" height="24" rx="9" fill="var(--action-soft)" />
      <circle cx="90" cy="154" r="3" fill="var(--action)" />
      <rect x="100" y="151" width="30" height="6" rx="3" fill="var(--action)" opacity=".9" />
      <g fill="var(--dim)" opacity=".55">
        <circle cx="88" cy="188" r="2.6" />
        <circle cx="88" cy="216" r="2.6" />
        <circle cx="88" cy="244" r="2.6" />
      </g>
      <g fill="var(--line-strong)">
        <rect x="98" y="185" width="34" height="6" rx="3" />
        <rect x="98" y="213" width="42" height="6" rx="3" />
        <rect x="98" y="241" width="26" height="6" rx="3" />
      </g>
      <circle cx="88" cy="316" r="9" fill="var(--action-soft)" />
      <rect x="104" y="310" width="28" height="5" rx="2.5" fill="var(--line-strong)" />
      <rect x="104" y="320" width="18" height="4" rx="2" fill="var(--line-strong)" opacity=".7" />

      <!-- 内容区标题 -->
      <rect x="184" y="128" width="150" height="12" rx="6" fill="var(--ink)" opacity=".86" />
      <rect x="184" y="150" width="96" height="6" rx="3" fill="var(--line-strong)" />
      <rect x="470" y="122" width="74" height="24" rx="12" fill="var(--action)" />
      <circle cx="485" cy="134" r="2.2" fill="var(--paper)" />
      <rect x="492" y="131.5" width="36" height="5" rx="2.5" fill="var(--paper)" opacity=".95" />

      <!-- 已连接 / 进行中 的主状态条 -->
      <rect x="184" y="178" width="360" height="62" rx="16" fill="var(--soft)" />
      <circle cx="212" cy="209" r="13" fill="var(--action)" />
      <path d="m206 209.5 4 4.2 8.2-9.4" stroke="var(--paper)" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round" />
      <rect x="236" y="198" width="132" height="8" rx="4" fill="var(--ink)" opacity=".8" />
      <rect x="236" y="214" width="88" height="6" rx="3" fill="var(--dim)" opacity=".55" />
      <circle cx="514" cy="209" r="7" stroke="var(--action)" stroke-opacity=".28" stroke-width="1.4" />
      <circle cx="514" cy="209" r="3" fill="var(--action)" />

      <!-- 左：页面缩略卡 -->
      <rect x="184" y="256" width="170" height="112" rx="16" fill="var(--paper)" stroke="var(--line-strong)" stroke-width="1" />
      <rect x="198" y="270" width="142" height="44" rx="10" fill="var(--soft)" />
      <rect x="208" y="280" width="54" height="6" rx="3" fill="var(--ink)" opacity=".32" />
      <rect x="208" y="292" width="86" height="4" rx="2" fill="var(--line-strong)" />
      <rect x="208" y="300" width="64" height="4" rx="2" fill="var(--line-strong)" />
      <rect x="198" y="328" width="92" height="6" rx="3" fill="var(--muted)" opacity=".55" />
      <rect x="198" y="342" width="54" height="5" rx="2.5" fill="var(--line-strong)" />

      <!-- 右：执行步骤卡 -->
      <rect x="372" y="256" width="172" height="112" rx="16" fill="var(--soft)" />
      <circle cx="392" cy="278" r="5" fill="var(--action)" />
      <path d="m389.8 278 1.7 1.8 3.2-3.6" stroke="var(--paper)" stroke-width="1.3" stroke-linecap="round" stroke-linejoin="round" />
      <rect x="406" y="275" width="88" height="6" rx="3" fill="var(--ink)" opacity=".55" />
      <circle cx="392" cy="302" r="5" fill="var(--action)" />
      <path d="m389.8 302 1.7 1.8 3.2-3.6" stroke="var(--paper)" stroke-width="1.3" stroke-linecap="round" stroke-linejoin="round" />
      <rect x="406" y="299" width="64" height="6" rx="3" fill="var(--ink)" opacity=".55" />
      <circle cx="392" cy="326" r="4.5" stroke="var(--action)" stroke-opacity=".5" stroke-width="1.8" />
      <rect x="406" y="323" width="102" height="6" rx="3" fill="var(--line-strong)" />
    </g>

    <!-- 指针与轻触涟漪 -->
    <circle cx="344" cy="306" r="24" fill="var(--action-soft)" />
    <circle cx="344" cy="306" r="14" stroke="var(--action)" stroke-opacity=".32" stroke-width="1.4" />
    <path
      class="pointer"
      d="M340 298v27l7.2-7.4 4.8 10.4 5.6-2.6-4.8-10.2 10-1.6Z"
      fill="var(--ink)"
      stroke="var(--paper)"
      stroke-width="1.6"
      stroke-linejoin="round"
    />

    <!-- 浮动结果卡 -->
    <g class="receipt">
      <rect x="22" y="398" width="196" height="54" rx="18" fill="var(--paper)" stroke="var(--line-strong)" stroke-width="1.1" />
      <circle cx="52" cy="425" r="13" fill="var(--action)" />
      <path d="m46 425.5 4 4.2 8.2-9.4" stroke="var(--paper)" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round" />
      <rect x="76" y="415" width="88" height="7" rx="3.5" fill="var(--ink)" opacity=".82" />
      <rect x="76" y="429" width="56" height="6" rx="3" fill="var(--line-strong)" />
    </g>
  </svg>
</template>
<script setup lang="ts">
defineProps<{ mode: 'search' | 'login' }>()
</script>
<style scoped>
.empty-sketch {
  display: block;
  width: 100px;
  height: auto;
  margin-inline: auto;
  overflow: visible;
  color: var(--ink);
}
.illustration {
  display: block;
  width: 100%;
  max-width: 600px;
  height: auto;
  overflow: visible;
  color: var(--ink);
}
.browser {
  filter: drop-shadow(0 22px 36px rgba(0, 0, 0, 0.08));
}
.receipt {
  filter: drop-shadow(0 14px 24px rgba(0, 0, 0, 0.1));
}
.pointer {
  filter: drop-shadow(0 4px 6px rgba(0, 0, 0, 0.14));
}
:global(html.dark) .browser {
  filter: drop-shadow(0 22px 36px rgba(0, 0, 0, 0.5));
}
:global(html.dark) .receipt {
  filter: drop-shadow(0 14px 24px rgba(0, 0, 0, 0.55));
}
:global(html.dark) .pointer {
  filter: drop-shadow(0 4px 6px rgba(0, 0, 0, 0.5));
}
@media (prefers-reduced-motion: no-preference) {
  .pointer {
    transition: transform 0.4s var(--ease-out);
  }
  .illustration:hover .pointer {
    transform: translate(-3px, -4px);
  }
}
</style>
