<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from "vue";
import type { CSSProperties } from "vue";
import { useSwipe } from "@vueuse/core";
import type { AndroidLyricRenderMode } from "@shared/types/settings";
import { useMediaStore } from "@/stores/media";
import { useStatusStore } from "@/stores/status";
import { useSettingsStore } from "@/stores/settings";
import { useFavorite } from "@/composables/useFavorite";
import { usePlaylistPicker } from "@/composables/usePlaylistPicker";
import { useResponsiveLayout } from "@/composables/useResponsiveLayout";
import * as player from "@/core/player";
import { formatTime } from "@/utils/time";
import { isAndroid, isAndroidNative, isAndroidPreview, resolveCoverUrl } from "@/services/bridge";

import PlayerCover from "./PlayerCover.vue";
import PlayerData from "./PlayerData.vue";
import AndroidMainLyricHost from "./AndroidMainLyricHost.vue";
import AMLLLyrics from "@/components/player/Lyrics/AMLLLyrics.vue";
import WavySeekBar from "@/components/ui/WavySeekBar.vue";
import QuickActionsMenu from "@/components/player/QuickActionsMenu.vue";
import OrientationOverlay from "./OrientationOverlay.vue";
import BottomSpectrum from "./BottomSpectrum.vue";
import QueuePanel from "./QueuePanel.vue";
import QualityControl from "@/components/player/QualityControl.vue";
import { usePlaybackTime } from "@/composables/usePlaybackTime";
import { useOrientationTransition } from "@/composables/useOrientationTransition";
import { getCurrentTime } from "@/services/playback";
import { queueLength } from "@/stores/queue";
import IconFavorite from "~icons/material-symbols/favorite-rounded";
import IconFavoriteOutline from "~icons/material-symbols/favorite-outline-rounded";
import IconLucideFullscreen from "~icons/lucide/fullscreen";
import IconLucideMinimize from "~icons/lucide/minimize";
import IconLucideChevronDown from "~icons/lucide/chevron-down";
import IconLucideEyeOff from "~icons/lucide/eye-off";
import IconLucideTextQuote from "~icons/lucide/text-quote";
import IconLucideUser from "~icons/lucide/user";
import IconLucideDisc3 from "~icons/lucide/disc-3";
import IconLucideListMusic from "~icons/lucide/list-music";
import IconLucideVolume1 from "~icons/lucide/volume-1";
import IconLucideVolume2 from "~icons/lucide/volume-2";
import IconLucideVolumeX from "~icons/lucide/volume-x";
import IconLucideListPlus from "~icons/lucide/list-plus";
import PlaylistPickerDialog from "@/components/modals/PlaylistPickerDialog.vue";

type MobilePageType = "info" | "lyric";

const emit = defineEmits<{
  (e: "collapse"): void;
}>();

const media = useMediaStore();
const status = useStatusStore();
const settings = useSettingsStore();
const fav = useFavorite();
const {
  open: pickerOpen,
  tracks: pickerTracks,
  mode: pickerMode,
  openPicker,
} = usePlaylistPicker();
const { isAndroidTablet, isAndroidPhone, isPortrait, isPhoneLandscape, height } =
  useResponsiveLayout();

const {
  isPlaying,
  isLoading,
  position,
  duration,
  repeatMode,
  shuffleMode,
  heartMode,
  fmMode,
  showLyric,
} = storeToRefs(status);

const mobileStart = ref<HTMLElement | null>(null);
const infoCoverRef = ref<HTMLElement | null>(null);
/** 信息块容器：测量信息行是否已经把标题顶到封面上 */
const infoSongDataRef = ref<HTMLElement | null>(null);
/** PlayerData 实例：Hero 文案层取「标题顶 → 歌手底」并集矩形用 */
const infoPlayerDataRef = ref<InstanceType<typeof PlayerData> | null>(null);
const lyricCoverRef = ref<HTMLElement | null>(null);

const pageTransitionDisabled = ref(false);
const savedPageType = ref<MobilePageType>(status.mobileFullPlayerPage);
const DIRECTION_LOCK_TOLERANCE = 8;
const HERO_TRANSITION = "all 0.46s cubic-bezier(0.22, 1, 0.36, 1)";
/** 封面飞行时长：落地交接以它的 transitionend 为准，不靠定时器猜 */
const HERO_COVER_DURATION_MS = 500;
/** Hero 封面专用过渡：只跑合成器属性（transform + 圆角），动画期间零布局零重绘 */
const HERO_COVER_TRANSITION = `transform ${HERO_COVER_DURATION_MS}ms cubic-bezier(0.25, 1, 0.5, 1), border-radius ${HERO_COVER_DURATION_MS}ms cubic-bezier(0.25, 1, 0.5, 1)`;
/** 兜底落地：过渡被打断、transitionend 丢失时也必须收尾 */
const HERO_HANDOFF_FALLBACK_MS = HERO_COVER_DURATION_MS + 400;

const hasLyric = computed(() => media.parsedLyric.length > 0 || media.lyricLoading);
/**
 * 封面统一取原图（与 PlayerCover 同源）
 *
 * 歌词页头部的 50px 小封面曾经用 300px 缩略图，落地瞬间等于从 1024 的原图换到另一张
 * 不同分辨率的位图：重采样差异 + 另一份 SImg 缓存条目各自挂载，就是竖屏落地时封面的「闪」。
 * 两个状态共用同一个 url，落地只剩几何变化，画面逐像素连续。
 */
const lyricCoverSrc = computed(() => media.track?.coverOriginal || media.track?.cover);
const pageTypes = computed<MobilePageType[]>(() => (hasLyric.value ? ["info", "lyric"] : ["info"]));
const totalPages = computed(() => pageTypes.value.length);
const pageIndex = ref(Math.max(0, pageTypes.value.indexOf(savedPageType.value)));
const isPadPortrait = computed(() => isAndroidTablet.value && isPortrait.value);
const enableWordBlockSegmentation = computed(() => isAndroidPhone.value && isPortrait.value);
/** 歌词底部排除区高度：与 .lyric-floating-controls 使用同一尺寸，避免底栏区域和歌词预留高度脱节。 */
const lyricBottomExclusionPx = computed(() => Math.max(260, Math.min(320, height.value * 0.3)));
const hasTrack = computed(() => Boolean(media.track));
const volumePercent = computed(() => Math.round(status.volume * 100));
const landscapeQueueBadgeText = computed(() =>
  queueLength.value > 999 ? "999+" : String(queueLength.value),
);
const landscapeVolumePopoverOpen = ref(false);
/** 横屏切换歌词列：列宽瞬切后用 transform 把封面从旧几何补到新几何 */
const LANDSCAPE_COVER_FLIP_MS = 320;
const LANDSCAPE_COVER_FLIP_TRANSITION = `transform ${LANDSCAPE_COVER_FLIP_MS}ms cubic-bezier(0.22, 1, 0.36, 1)`;
/** 信息块文字宽度随列宽变化，位置没法用 transform 表达，单独做一次淡入 */
const LANDSCAPE_INFO_REVEAL_DELAY_MS = 160;
const landscapeInfoHidden = ref(false);
const landscapeFlipping = ref(false);
let landscapeFlipFrame = 0;
let landscapeFlipTimer = 0;
let landscapeInfoTimer = 0;

const lastLandscapeVolume = ref(status.volume || 0.7);
/** Android 主播放器逐词实现由歌词渲染引擎统一选择。 */
const androidLyricRenderMode = computed<AndroidLyricRenderMode>(() =>
  isAndroid && settings.lyric.engine === "kotlin" ? "kotlin" : "legacy",
);
const usesNativeKotlinLyricClock = computed(
  () => isAndroidNative && androidLyricRenderMode.value === "kotlin",
);

/** 横屏切换动画协调器 */
const {
  phase: orientationPhase,
  isImmersiveLandscape,
  enter: enterImmersiveLandscape,
  exit: exitImmersiveLandscape,
  registerLandscapeCover,
} = useOrientationTransition();

/** 横屏封面元素 ref，供 Hero 揭幕测量目标位置 */
const landscapeCoverRef = ref<HTMLElement | null>(null);

/** 仅 Android 物理手机竖屏时允许主动进入沉浸式横屏 */
const canEnterImmersive = computed(() => isAndroidPhone.value && isPortrait.value);
/** 手机横屏始终提供退出入口，避免状态滞后时无法回到竖屏 */
const canExitLandscape = computed(() => isAndroidPhone.value && isPhoneLandscape.value);

/** 手机横屏手动隐藏播放页元信息（顶栏+底栏），轻触屏幕恢复 */
const uiHidden = ref(false);
const canHideUi = computed(() => isPhoneLandscape.value);
const onHideUi = () => {
  if (canHideUi.value) uiHidden.value = true;
};
const onTapRestoreUi = () => {
  uiHidden.value = false;
};

/** 进入沉浸式横屏 */
const onEnterImmersive = async () => {
  await enterImmersiveLandscape(resolveCoverUrl(media.track?.cover) || "");
};

/** 退出沉浸式横屏 */
const onExitImmersive = async () => {
  await exitImmersiveLandscape(resolveCoverUrl(media.track?.cover) || "");
};

/** 横屏顶栏收起按钮优先恢复竖屏，竖屏时才关闭播放器 */
const onTopBarCollapse = async () => {
  if (canExitLandscape.value || isImmersiveLandscape.value) {
    await onExitImmersive();
    return;
  }
  emit("collapse");
};

const setLandscapeVolumeThrottled = useThrottleFn((volume: number): void => {
  player.setVolume(volume);
}, 80);

const onLandscapeVolumeWheel = (event: WheelEvent): void => {
  const delta = event.deltaY < 0 ? 0.05 : -0.05;
  const next = Math.max(0, Math.min(1, status.volume + delta));
  setLandscapeVolumeThrottled(next);
};

const toggleLandscapeMute = (): void => {
  if (status.volume > 0) {
    lastLandscapeVolume.value = status.volume;
    player.setVolume(0);
  } else {
    player.setVolume(lastLandscapeVolume.value || 0.7);
  }
};

const currentPageType = computed<MobilePageType>(() => pageTypes.value[pageIndex.value] ?? "info");
/** 横屏是否展示歌词列：无歌词或用户主动隐藏时收起，封面随之中置 */
const landscapeLyricVisible = computed(() => hasLyric.value && showLyric.value);
const lyricRendererVisible = computed(() =>
  isPhoneLandscape.value ? landscapeLyricVisible.value : currentPageType.value === "lyric",
);
const lyricRendererInteractive = computed(
  () =>
    lyricRendererVisible.value &&
    !status.fullQueueOpen &&
    !heroTransitionActive.value &&
    !uiHidden.value,
);
const isPhonePortraitLyricOpen = computed(
  () => !isPhoneLandscape.value && currentPageType.value === "lyric",
);
const heroTransitionActive = ref(false);
const heroTransitionDirection = ref<"open" | "close">("open");

/** 信息块与封面之间的最小安全间距：低于此值说明信息行已经把标题顶到封面上 */
const INFO_COMPACT_MIN_GAP_PX = 6;
/**
 * 退出紧凑排版所需的富余量
 *
 * 紧凑排版本身会让「可用高度」变多、「需要高度」变少（封面略缩 + 字号行距收紧），
 * 若用窄阈值回退，会在临界点反复切换。只有富余量远大于紧凑排版省下的空间时才回退。
 */
const INFO_COMPACT_RELAX_SLACK_PX = 84;

/** 信息过多时启用紧凑排版（行距/字号收紧 + 封面略缩） */
const infoCompact = ref(false);

/**
 * 测量信息块顶部与封面底部的实际间距，决定是否启用紧凑排版
 *
 * 竖屏信息区是绝对定位、底边固定的容器，行数越多只会向上生长；注释、专辑、
 * 播放来源都是可选项，所以不能按固定行数判断，只能量真实间距。
 */
const measureInfoCompact = (): void => {
  const data = infoSongDataRef.value;
  const cover = infoCoverRef.value;
  if (!data || !cover) return;
  if (isPhoneLandscape.value || isPadPortrait.value) {
    infoCompact.value = false;
    data.style.removeProperty("--song-data-max-height");
    return;
  }
  // Hero 转场期间标题/封面由浮层接管，量到的 rect 不可信
  if (heroTransitionActive.value) return;
  const dataRect = data.getBoundingClientRect();
  const coverRect = cover.getBoundingClientRect();
  // 信息块底边由「绝对定位 + 固定 bottom」决定，不随紧凑排版变化，可作为可用高度的锚点
  const available = Math.floor(dataRect.bottom - coverRect.bottom - INFO_COMPACT_MIN_GAP_PX);
  // scrollHeight 不受截断影响：截断后仍能拿到真实内容高度，避免「截断→判定放得下→取消截断」抖动
  const needed = Math.ceil(data.scrollHeight);
  if (!infoCompact.value) {
    if (needed > available) infoCompact.value = true;
  } else if (available - needed > INFO_COMPACT_RELAX_SLACK_PX) {
    infoCompact.value = false;
  }
  // 兜底：即便紧凑排版仍放不下，就把信息块按可用高度截断，
  // 保证标题永远停在封面下方（标题是首行不会被裁，多出来的次要行被裁掉）
  if (needed > available && available > 0) {
    data.style.setProperty("--song-data-max-height", `${available}px`);
  } else {
    data.style.removeProperty("--song-data-max-height");
  }
};

/** 在 DOM 更新后补测一次 */
const scheduleInfoCompactMeasure = (): void => {
  void nextTick(measureInfoCompact);
};

// ResizeObserver 在布局完成后回调，比 window.resize 更可靠（切歌、行数变化、视口变化都会触发）
useResizeObserver(mobileStart, scheduleInfoCompactMeasure);
useResizeObserver(infoSongDataRef, scheduleInfoCompactMeasure);
useEventListener(window, "resize", scheduleInfoCompactMeasure);

watch(
  () => [
    media.track?.id,
    media.track?.comment,
    media.track?.album?.name,
    settings.player.showPlaybackSource,
    height.value,
  ],
  scheduleInfoCompactMeasure,
);
watch(heroTransitionActive, (active) => {
  if (!active) scheduleInfoCompactMeasure();
});

onMounted(scheduleInfoCompactMeasure);
/** Hero 文案层当前状态：info = 信息页大标题居中，lyric = 歌词页小标题左对齐 */
const heroSongState = ref<"info" | "lyric">("lyric");
const heroCoverStyle = ref<CSSProperties>({});
const heroTitleStyle = ref<CSSProperties>({});
const heroArtistStyle = ref<CSSProperties>({});
/** 信息页元信息行（Hero 不飞行的注释/标签/专辑/播放来源行）显隐：歌词页停留期间保持隐藏 */
const infoMetaVisible = ref(currentPageType.value !== "lyric");
const pendingLyricControlsReveal = ref(false);
const heroCoverLayerRef = ref<HTMLElement | null>(null);
const heroTitleRef = ref<HTMLElement | null>(null);
const heroArtistRef = ref<HTMLElement | null>(null);
const lyricTitleRef = ref<HTMLElement | null>(null);
const lyricArtistRef = ref<HTMLElement | null>(null);
let heroTransitionTimer = 0;
let heroTransitionFrame = 0;

const getHeroStyle = (rect: DOMRect, transition = "none", contentWidth = false): CSSProperties => ({
  position: "fixed",
  left: `${rect.left}px`,
  top: `${rect.top}px`,
  // 文本行必须让宽度由内容决定：按测量矩形写死宽度时，长歌名会被 text-overflow 截成「三字 + 省略号」
  width: contentWidth ? "max-content" : `${rect.width}px`,
  height: `${rect.height}px`,
  transition,
});

const getHeroFlightStyles = (
  sourceRect: DOMRect,
  targetRect: DOMRect,
  options: {
    transition: string;
    sourceRadius?: number;
    targetRadius?: number;
    proportional?: boolean;
    contentWidth?: boolean;
    /** 文本行专用：落地时的缩放比按字号比例给出，避免用矩形高度算出偏差导致交接时字号跳变 */
    flightScale?: number;
  },
): { init: CSSProperties; flight: CSSProperties } => {
  const {
    transition,
    sourceRadius = 0,
    targetRadius = 0,
    proportional = false,
    contentWidth = false,
    flightScale,
  } = options;
  const layoutRect = sourceRect.height >= targetRect.height ? sourceRect : targetRect;
  const toStyle = (rect: DOMRect, radius: number, trans: string): CSSProperties => {
    const useFlightScale = rect === targetRect && flightScale;
    const scaleY = useFlightScale ? flightScale! : rect.height / layoutRect.height;
    const scaleX = useFlightScale || proportional ? scaleY : rect.width / layoutRect.width;
    const dx = rect.left - layoutRect.left;
    const dy = rect.top - layoutRect.top;
    return {
      ...getHeroStyle(layoutRect, trans, contentWidth),
      borderRadius: radius ? `${radius / scaleX}px` : undefined,
      transformOrigin: "0 0",
      transform: `translate3d(${dx}px, ${dy}px, 0) scale(${scaleX}, ${scaleY})`,
    };
  };
  return {
    init: toStyle(sourceRect, sourceRadius, "none"),
    flight: toStyle(targetRect, targetRadius, transition),
  };
};

/**
 * Hero 封面样式：底色图用 background-image 绘制
 *
 * 换成新挂载的 <SImg> 时它会先显示占位图再淡入，飞行途中就会闪一下；
 * 背景图直接复用浏览器已解码的位图，起飞第一帧就是正确画面。
 */
/**
 * 落地交接必须与真实元素同帧完成
 *
 * 浮层与真实元素交叉淡出时，两套渲染（缩放过的文本、另一张位图的封面）会同时可见，
 * 落地瞬间就表现为歌名/歌手/封面「闪」一下。这里改为直接把浮层熄灭，只延迟卸载，
 * 避免合成层在同一帧被拆除引发的重绘闪烁。
 */
const HERO_LAYER_UNMOUNT_DELAY_MS = 200;
const heroLayerConcealed = ref(false);
let heroLayerUnmountTimer = 0;

const heroCoverLayerStyle = computed<CSSProperties>(() => ({
  ...heroCoverStyle.value,
  backgroundImage: lyricCoverSrc.value ? `url("${lyricCoverSrc.value}")` : undefined,
}));

const clearHeroTransitionFrame = (): void => {
  if (!heroTransitionFrame) return;
  cancelAnimationFrame(heroTransitionFrame);
  heroTransitionFrame = 0;
};

const scheduleHeroTransitionFrame = (callback: () => void): void => {
  clearHeroTransitionFrame();
  heroTransitionFrame = requestAnimationFrame(() => {
    heroTransitionFrame = 0;
    callback();
  });
};

onBeforeUnmount(() => {
  window.clearTimeout(heroTransitionTimer);
  window.clearTimeout(heroLayerUnmountTimer);
  window.clearTimeout(landscapeFlipTimer);
  window.clearTimeout(landscapeInfoTimer);
  cancelAnimationFrame(landscapeFlipFrame);
  clearHeroTransitionFrame();
});

const getVisibleCoverRect = (containerEl: HTMLElement | null): DOMRect | undefined => {
  const coverEl = containerEl?.firstElementChild as HTMLElement | null;
  return coverEl?.getBoundingClientRect() ?? containerEl?.getBoundingClientRect();
};

const getActiveHeroRect = (
  heroEl: HTMLElement | null,
  fallbackRectResolver: () => DOMRect | undefined,
): DOMRect | undefined => {
  if (heroTransitionActive.value) {
    const activeRect = heroEl?.getBoundingClientRect();
    if (activeRect) return activeRect;
  }
  return fallbackRectResolver();
};

/** Hero 文本行的基准字号：与 .lyric-hero-song-data 的 CSS 表达式保持一致 */
const heroBaseFontPx = (): number =>
  Math.min(16, Math.max(12, (14 / 1080) * (height.value || window.innerHeight)));

/** 取落地元素的字号（元素缺失时回退），用于按字号比例算出文本行的缩放比 */
const fontPxOf = (el: HTMLElement | null | undefined, fallback: number): number => {
  if (!el) return fallback;
  const size = parseFloat(getComputedStyle(el).fontSize);
  return Number.isFinite(size) && size > 0 ? size : fallback;
};

/**
 * 取元素的「视觉圆角」：CSS 圆角 × 自身变换的缩放
 *
 * PlayerCover 暂停时整体 scale-90，它的 32px 圆角实际只画出 28.8px；
 * 浮层落地时若按 CSS 值补间，交接就会看到圆角突然收紧，这里按真实渲染值换算。
 */
const visualRadiusOf = (el: Element | null | undefined, fallback: number): number => {
  if (!el) return fallback;
  const style = getComputedStyle(el);
  const radius = parseFloat(style.borderRadius);
  if (!Number.isFinite(radius)) return fallback;
  if (!style.transform || style.transform === "none") return radius;
  const scale = Math.abs(new DOMMatrixReadOnly(style.transform).a);
  return scale > 0 ? radius * scale : radius;
};

const finishHeroTransition = (): void => {
  window.clearTimeout(heroTransitionTimer);
  heroTransitionTimer = 0;
  clearHeroTransitionFrame();
  // 熄灭与「真实元素出现」在同一次样式计算里生效：不叠化、也不留空档
  heroTransitionActive.value = false;
  heroLayerConcealed.value = true;
  window.clearTimeout(heroLayerUnmountTimer);
  heroLayerUnmountTimer = window.setTimeout(() => {
    heroLayerUnmountTimer = 0;
    heroLayerConcealed.value = false;
  }, HERO_LAYER_UNMOUNT_DELAY_MS);
  if (heroTransitionDirection.value === "close") {
    // 元信息行在返程开始时已开始淡入，落地即完整，无需在此补显
    pendingLyricControlsReveal.value = false;
  } else if (pendingLyricControlsReveal.value && currentPageType.value === "lyric") {
    pendingLyricControlsReveal.value = false;
    requestAnimationFrame(() => {
      showLyricControls();
    });
  }
};

/** 交接以封面飞行的 transitionend 为准：掉帧时定时器会早于飞行结束，定时器只做兜底 */
const armHeroHandoff = (): void => {
  window.clearTimeout(heroTransitionTimer);
  heroTransitionTimer = window.setTimeout(finishHeroTransition, HERO_HANDOFF_FALLBACK_MS);
};

/** 封面 transform 过渡结束即 Hero 已精确落在目标几何上，此时才允许交接 */
const onHeroCoverTransitionEnd = (event: TransitionEvent): void => {
  if (event.propertyName !== "transform" || !heroTransitionActive.value) return;
  finishHeroTransition();
};

const openLyricPage = async (): Promise<void> => {
  armSeekGuard();
  if (
    !hasLyric.value ||
    (heroTransitionActive.value && heroTransitionDirection.value === "open") ||
    (!heroTransitionActive.value && currentPageType.value === "lyric")
  ) {
    return;
  }
  // 元信息行在整段飞行里淡出：空带随标题/歌手收拢一起消失，不会被瞬间隐藏成硬空洞
  infoMetaVisible.value = false;
  const sourceCoverRect = getActiveHeroRect(heroCoverLayerRef.value, () =>
    getVisibleCoverRect(infoCoverRef.value),
  );
  // 信息页标题/歌手是居中排版，Hero 行得先落在它们的真实横向位置上
  const sourceTitleRect = getActiveHeroRect(
    heroTitleRef.value,
    () => infoPlayerDataRef.value?.getHeroTitleRect() ?? undefined,
  );
  const sourceArtistRect = getActiveHeroRect(
    heroArtistRef.value,
    () => infoPlayerDataRef.value?.getHeroArtistRect() ?? undefined,
  );
  if (!sourceCoverRect || !sourceTitleRect || !sourceArtistRect) {
    pageIndex.value = pageTypes.value.indexOf("lyric");
    showLyricControls();
    return;
  }
  // 歌词页常驻在 DOM（仅透明度为 0），终点矩形在切页前测量即可，无需等一次提交
  const targetCoverRect = getVisibleCoverRect(lyricCoverRef.value);
  const targetTitleRect = lyricTitleRef.value?.getBoundingClientRect();
  const targetArtistRect = lyricArtistRef.value?.getBoundingClientRect();
  if (!targetCoverRect || !targetTitleRect || !targetArtistRect) {
    pageIndex.value = pageTypes.value.indexOf("lyric");
    showLyricControls();
    return;
  }
  pendingLyricControlsReveal.value = true;
  window.clearTimeout(heroTransitionTimer);
  heroTransitionDirection.value = "open";
  const coverFlight = getHeroFlightStyles(sourceCoverRect, targetCoverRect, {
    transition: HERO_COVER_TRANSITION,
    sourceRadius: visualRadiusOf(infoCoverRef.value?.firstElementChild, 32),
    targetRadius: visualRadiusOf(lyricCoverRef.value, 6),
  });
  const titleFlight = getHeroFlightStyles(sourceTitleRect, targetTitleRect, {
    transition: HERO_TRANSITION,
    proportional: true,
    contentWidth: true,
    // 字号比例决定缩放：矩形高度受行高/内距影响，直接用作 scale 会让落地后字号比真实标题大一点
    flightScale: fontPxOf(lyricTitleRef.value, 18) / (heroBaseFontPx() * 2),
  });
  const artistFlight = getHeroFlightStyles(sourceArtistRect, targetArtistRect, {
    transition: HERO_TRANSITION,
    proportional: true,
    contentWidth: true,
    flightScale: fontPxOf(lyricArtistRef.value, 13) / (heroBaseFontPx() * 1.2),
  });

  // Hero 首帧必须与切页落在同一次布局里：分两次提交时中间会画出信息页整块元信息
  //（标题跑马灯还在滚动），即转场开始处看到的残留
  heroTransitionActive.value = true;
  heroCoverStyle.value = coverFlight.init;
  heroSongState.value = "info";
  heroTitleStyle.value = titleFlight.init;
  heroArtistStyle.value = artistFlight.init;
  pageIndex.value = pageTypes.value.indexOf("lyric");
  showLyricControls();
  await nextTick();
  // 强制一次同步样式解析，让 init 成为过渡基线，否则 RAF 内直接写成 flight 不会触发过渡
  heroCoverLayerRef.value?.getBoundingClientRect();
  heroTitleRef.value?.getBoundingClientRect();
  scheduleHeroTransitionFrame(() => {
    heroSongState.value = "lyric";
    heroCoverStyle.value = coverFlight.flight;
    heroTitleStyle.value = titleFlight.flight;
    heroArtistStyle.value = artistFlight.flight;
  });
  armHeroHandoff();
};

const closeLyricPage = async (): Promise<void> => {
  armSeekGuard();
  if (
    (heroTransitionActive.value && heroTransitionDirection.value === "close") ||
    (!heroTransitionActive.value && currentPageType.value !== "lyric")
  ) {
    return;
  }
  const sourceCoverRect = getActiveHeroRect(heroCoverLayerRef.value, () =>
    getVisibleCoverRect(lyricCoverRef.value),
  );
  // 上一段 Hero 仍在飞行时从它当前的实时位置接续
  const sourceTitleRect = getActiveHeroRect(heroTitleRef.value, () =>
    lyricTitleRef.value?.getBoundingClientRect(),
  );
  const sourceArtistRect = getActiveHeroRect(heroArtistRef.value, () =>
    lyricArtistRef.value?.getBoundingClientRect(),
  );
  if (!sourceCoverRect || !sourceTitleRect || !sourceArtistRect) {
    infoMetaVisible.value = true;
    finishHeroTransition();
    pageIndex.value = pageTypes.value.indexOf("info");
    return;
  }

  // 歌词页常驻在 DOM（仅透明度为 0），终点矩形在切页前测量即可，无需等一次提交。
  // 但信息页此刻仍带着 .lyric-sheet-open 的 16px 上移位移，而 Hero 飞行期该位移会被归零，
  // 直接量到的终点整体偏高：Hero 一撤、真实元素回到原位，封面 / 标题 / 歌手就会往下跳一下。
  const infoPageEl = infoCoverRef.value?.closest<HTMLElement>(".info-page");
  const infoPageTransform = infoPageEl ? getComputedStyle(infoPageEl).transform : "none";
  const infoPageShiftY =
    !infoPageTransform || infoPageTransform === "none"
      ? 0
      : new DOMMatrixReadOnly(infoPageTransform).m42;
  const toRestRect = (rect: DOMRect | null | undefined): DOMRect | undefined => {
    if (!rect || infoPageShiftY === 0) return rect ?? undefined;
    return new DOMRect(rect.x, rect.y - infoPageShiftY, rect.width, rect.height);
  };
  const targetCoverRect = toRestRect(getVisibleCoverRect(infoCoverRef.value));
  // 信息页标题/歌手居中排版，返程末帧必须回到它们各自的真实横向位置
  const targetTitleRect = toRestRect(infoPlayerDataRef.value?.getHeroTitleRect());
  const targetArtistRect = toRestRect(infoPlayerDataRef.value?.getHeroArtistRect());
  window.clearTimeout(heroTransitionTimer);
  heroTransitionDirection.value = "close";
  pendingLyricControlsReveal.value = false;
  hideLyricControls();
  // 元信息行在整段返程里淡入：Hero 落地时信息页已完整，不再出现标题/歌手之间的空带
  infoMetaVisible.value = true;
  if (!targetCoverRect || !targetTitleRect || !targetArtistRect) {
    finishHeroTransition();
    pageIndex.value = pageTypes.value.indexOf("info");
    return;
  }
  const coverFlight = getHeroFlightStyles(sourceCoverRect, targetCoverRect, {
    transition: HERO_COVER_TRANSITION,
    sourceRadius: visualRadiusOf(lyricCoverRef.value, 6),
    targetRadius: visualRadiusOf(infoCoverRef.value?.firstElementChild, 32),
  });
  const titleFlight = getHeroFlightStyles(sourceTitleRect, targetTitleRect, {
    transition: HERO_TRANSITION,
    proportional: true,
    contentWidth: true,
  });
  const artistFlight = getHeroFlightStyles(sourceArtistRect, targetArtistRect, {
    transition: HERO_TRANSITION,
    proportional: true,
    contentWidth: true,
  });

  // Hero 首帧必须与切页落在同一次布局里，否则中间会画出信息页整块元信息（封面 + 标题 + 全部行）
  heroTransitionActive.value = true;
  heroCoverStyle.value = coverFlight.init;
  heroSongState.value = "lyric";
  heroTitleStyle.value = titleFlight.init;
  heroArtistStyle.value = artistFlight.init;
  pageIndex.value = pageTypes.value.indexOf("info");
  await nextTick();
  // 强制一次同步样式解析，让 init 成为过渡基线，否则 RAF 内直接写成 flight 不会触发过渡
  heroCoverLayerRef.value?.getBoundingClientRect();
  heroTitleRef.value?.getBoundingClientRect();
  scheduleHeroTransitionFrame(() => {
    heroSongState.value = "info";
    heroCoverStyle.value = coverFlight.flight;
    heroTitleStyle.value = titleFlight.flight;
    heroArtistStyle.value = artistFlight.flight;
  });
  armHeroHandoff();
};

watch(currentPageType, (value) => {
  savedPageType.value = value;
  status.mobileFullPlayerPage = value;
});

watch(pageTypes, (types) => {
  const nextIndex = types.indexOf(savedPageType.value);
  const nextPage = types[nextIndex >= 0 ? nextIndex : 0];
  pageTransitionDisabled.value = true;
  pageIndex.value = nextIndex >= 0 ? nextIndex : 0;
  // 这条路径不走 Hero 转场：元信息行随页面归属直接切换，否则停留页会整块停在隐藏态
  infoMetaVisible.value = nextPage !== "lyric";
  window.setTimeout(() => {
    pageTransitionDisabled.value = false;
  }, 80);
});

watch(isPhoneLandscape, (value) => {
  if (!value) status.fullQueueOpen = false;
});

watch(canHideUi, (value) => {
  if (!value) uiHidden.value = false;
});

watch(
  () => status.volume,
  (value) => {
    if (value > 0) lastLandscapeVolume.value = value;
  },
);

/** 横屏封面挂载后注册到状态机，供 Hero 揭幕测量终点位置 */
watch(landscapeCoverRef, (el) => {
  registerLandscapeCover(el);
});

const dragHandleStyle = computed(() => {
  const safeTop = "var(--mobile-safe-top, var(--safe-area-top, 0px))";
  const dragTop = `max(24px, ${safeTop})`;
  if (currentPageType.value === "lyric") {
    return {
      top: dragTop,
      left: "0",
      right: "70px",
      height: `calc(118px + ${safeTop} - ${dragTop})`,
    };
  }
  return {
    top: dragTop,
    left: "0",
    right: "0",
    height: `calc(56px + ${safeTop} + var(--page-zoom-100vh, 100vh) * 0.25 - ${dragTop})`,
  };
});

// contentTransform removed as we use Grid overlap now

const dragHandleRef = ref<HTMLElement | null>(null);
let dragValue = 0;
const CLOSE_THRESHOLD = 120;
const REVEAL_DISTANCE = 480;
const SPRING_TRANSITION =
  "transform 0.32s cubic-bezier(0.22, 1, 0.36, 1), opacity 0.32s cubic-bezier(0.22, 1, 0.36, 1)";
let parentEl: HTMLElement | null = null;
let mainEl: HTMLElement | null = null;
let dragStarted = false;
let rafId = 0;
let pendingDy = 0;

const writeStyles = (dy: number): void => {
  if (parentEl) {
    if (dy <= 0) {
      parentEl.style.transform = "";
    } else {
      const scale = Math.max(0.92, 1 - dy / 2400);
      parentEl.style.transform = `translate3d(0, ${dy}px, 0) scale(${scale})`;
    }
  }
  if (mainEl) {
    if (dy <= 0) {
      mainEl.style.opacity = "";
      mainEl.style.transform = "";
    } else {
      const progress = Math.min(dy / REVEAL_DISTANCE, 1);
      mainEl.style.opacity = String(progress);
      mainEl.style.transform = `scale(${0.9 + progress * 0.1})`;
    }
  }
};

const scheduleFlush = (dy: number): void => {
  pendingDy = dy;
  if (rafId) return;
  rafId = requestAnimationFrame(() => {
    rafId = 0;
    writeStyles(pendingDy);
  });
};

const beginDrag = (): void => {
  parentEl = (mobileStart.value?.closest(".full-player") as HTMLElement | null) ?? null;
  mainEl = document.getElementById("main") ?? document.getElementById("main-app-root") ?? null;
  if (parentEl) {
    parentEl.style.transition = "none";
    parentEl.style.willChange = "transform";
    parentEl.style.transformOrigin = "50% 0";
    parentEl.style.borderRadius = "28px";
    parentEl.style.backfaceVisibility = "hidden";
    parentEl.style.backdropFilter = "blur(48px)";
    parentEl.style.contain = "paint";
  }
  if (mainEl) {
    mainEl.style.transition = "none";
    mainEl.style.willChange = "transform, opacity";
  }
};

const clearWillChange = (): void => {
  if (parentEl) parentEl.style.willChange = "";
  if (mainEl) mainEl.style.willChange = "";
};

const resetInlineStyles = (): void => {
  if (parentEl) {
    parentEl.style.transition = "";
    parentEl.style.transform = "";
    parentEl.style.borderRadius = "";
    parentEl.style.transformOrigin = "";
    parentEl.style.willChange = "";
    parentEl.style.backfaceVisibility = "";
    parentEl.style.backdropFilter = "";
    parentEl.style.contain = "";
  }
  if (mainEl) {
    mainEl.style.transition = "";
    mainEl.style.opacity = "";
    mainEl.style.transform = "";
    mainEl.style.willChange = "";
  }
};

const finishCardDrag = (shouldClose: boolean): void => {
  if (rafId) {
    cancelAnimationFrame(rafId);
    rafId = 0;
  }

  if (shouldClose) {
    if (parentEl) {
      parentEl.style.transition = "";
    }
    if (mainEl) {
      mainEl.style.transition =
        "opacity 0.32s ease, transform 0.32s cubic-bezier(0.22, 1, 0.36, 1)";
      mainEl.style.opacity = "1";
      mainEl.style.transform = "scale(1)";
    }
    emit("collapse");
    window.setTimeout(() => {
      clearWillChange();
      resetInlineStyles();
    }, 400);
  } else {
    if (parentEl) {
      parentEl.style.transition = SPRING_TRANSITION;
      parentEl.style.borderRadius = "";
    }
    if (mainEl) mainEl.style.transition = SPRING_TRANSITION;
    writeStyles(0);
    window.setTimeout(() => {
      clearWillChange();
      resetInlineStyles();
    }, 360);
  }

  dragValue = 0;
};

let dragDirectionLock: "h" | "v" | null = null;

const { lengthX: topLengthX, lengthY: topLengthY } = useSwipe(dragHandleRef, {
  threshold: 0,
  passive: true,
  onSwipeStart: () => {
    dragDirectionLock = null;
    dragStarted = false;
  },
  onSwipe: () => {
    if (dragDirectionLock === "h") return;
    if (!dragDirectionLock) {
      const ax = Math.abs(topLengthX.value);
      const ay = Math.abs(topLengthY.value);
      if (Math.max(ax, ay) < DIRECTION_LOCK_TOLERANCE) return;
      dragDirectionLock = ay > ax ? "v" : "h";
      if (dragDirectionLock === "h") return;
    }
    if (!dragStarted) {
      beginDrag();
      dragStarted = true;
    }
    const dy = -topLengthY.value;
    dragValue = dy >= 0 ? dy : dy * 0.2;
    scheduleFlush(Math.max(dragValue, 0));
  },
  onSwipeEnd: () => {
    const wasDragging = dragStarted;
    dragDirectionLock = null;
    dragStarted = false;
    if (wasDragging) finishCardDrag(dragValue > CLOSE_THRESHOLD);
  },
});

let pointerCloseId: number | null = null;
let pointerCloseStartX = 0;
let pointerCloseStartY = 0;
let pointerCloseLocked: "h" | "v" | null = null;
let pointerCloseStarted = false;

const resetPointerCloseDrag = (): void => {
  pointerCloseId = null;
  pointerCloseLocked = null;
  pointerCloseStarted = false;
};

const onClosePointerDown = (event: PointerEvent): void => {
  event.preventDefault();
  event.stopPropagation();
  (event.currentTarget as HTMLElement).setPointerCapture?.(event.pointerId);
  pointerCloseId = event.pointerId;
  pointerCloseStartX = event.clientX;
  pointerCloseStartY = event.clientY;
  pointerCloseLocked = null;
  pointerCloseStarted = false;
  dragValue = 0;
};

const onClosePointerMove = (event: PointerEvent): void => {
  if (pointerCloseId !== event.pointerId) return;
  event.stopPropagation();
  const dx = event.clientX - pointerCloseStartX;
  const dy = event.clientY - pointerCloseStartY;
  if (!pointerCloseLocked) {
    if (Math.max(Math.abs(dx), Math.abs(dy)) < DIRECTION_LOCK_TOLERANCE) return;
    pointerCloseLocked = Math.abs(dy) > Math.abs(dx) ? "v" : "h";
    if (pointerCloseLocked === "v") {
      (event.currentTarget as HTMLElement).setPointerCapture?.(event.pointerId);
    }
  }
  if (pointerCloseLocked !== "v") return;
  event.preventDefault();
  if (!pointerCloseStarted) {
    beginDrag();
    pointerCloseStarted = true;
  }
  dragValue = dy >= 0 ? dy : dy * 0.2;
  scheduleFlush(Math.max(dragValue, 0));
};

/**
 * 把覆盖在封面上的轻点转交给封面切换
 *
 * 下滑关闭手柄是一条横跨顶部约 1/4 屏的透明带，正好盖住封面上半部分；
 * 未形成拖拽的轻点必须转发出去，否则用户会觉得"封面上半部分点不动"。
 */
const forwardTapToCoverToggle = (x: number, y: number): void => {
  const root = mobileStart.value;
  if (!root) return;
  const inside = (el: Element | null | undefined): boolean => {
    if (!el) return false;
    const rect = el.getBoundingClientRect();
    return x >= rect.left && x <= rect.right && y >= rect.top && y <= rect.bottom;
  };
  const lyricHeader = root.querySelector<HTMLElement>(".lyric-track-info");
  if (inside(infoCoverRef.value) || inside(lyricHeader)) toggleLyricByCover();
};

const onClosePointerEnd = (event: PointerEvent): void => {
  if (pointerCloseId !== event.pointerId) return;
  event.preventDefault();
  event.stopPropagation();
  (event.currentTarget as HTMLElement).releasePointerCapture?.(event.pointerId);
  const wasTap = !pointerCloseStarted && !pointerCloseLocked;
  const tapX = pointerCloseStartX;
  const tapY = pointerCloseStartY;
  const shouldClose = pointerCloseStarted && dragValue > CLOSE_THRESHOLD;
  const shouldRestore = pointerCloseStarted;
  resetPointerCloseDrag();
  if (shouldRestore) finishCardDrag(shouldClose);
  else if (wasTap) forwardTapToCoverToggle(tapX, tapY);
};

const onClosePointerCancel = (event: PointerEvent): void => {
  if (pointerCloseId !== event.pointerId) return;
  event.stopPropagation();
  (event.currentTarget as HTMLElement).releasePointerCapture?.(event.pointerId);
  const shouldRestore = pointerCloseStarted;
  resetPointerCloseDrag();
  if (shouldRestore) finishCardDrag(false);
};

const onSeekDragEnd = (value: number) => {
  player.seek(value);
};

const lyricControlsVisible = ref(false);
const lyricControlsWakeBlocking = ref(false);
const quickActionsOpen = ref(false);
/** 竖屏快捷操作面板选择器：面板打开期间其矩形从原生歌词层触摸命中区中排除 */
const QUICK_ACTIONS_PANEL_SELECTOR = ".quick-actions-popover";

/**
 * 原生歌词层的触摸排除区
 *
 * 原生 Canvas 歌词默认整屏吞噬触摸，歌词页的头部（封面/标题）与顶栏都是 WebView 元素，
 * 必须登记为排除区，否则点它们不会有任何响应；快捷操作面板打开时同样要排除。
 */
const lyricTouchExclusionSelector = computed(() => {
  const extra = quickActionsOpen.value ? `${QUICK_ACTIONS_PANEL_SELECTOR}, ` : "";
  if (currentPageType.value !== "lyric") return extra ? extra.slice(0, -2) : undefined;
  return `${extra}.lyric-track-info, .mobile-top-bar`;
});
let lyricControlsTimer = 0;
let lyricControlsWakeBlockTimer = 0;
let ignoreControlsClickUntil = 0;
let lyricPointerStart: { x: number; y: number; time: number; controlsTap: boolean } | null = null;
let lyricWakeShieldPointerStart: { id: number; x: number; y: number; time: number } | null = null;
const LYRIC_CONTROLS_AUTO_HIDE_MS = 3000;
const LYRIC_CONTROLS_TAP_THRESHOLD = 10;
const LYRIC_CONTROLS_WAKE_ZONE_MIN = 112;
const LYRIC_CONTROLS_WAKE_ZONE_MAX = 152;
const LYRIC_CONTROLS_WAKE_ZONE_RATIO = 0.16;
/** 歌词页 Hero 打开阶段沿用信息页底栏壳层，避免先卸载再挂载导致底栏闪一下。 */
const keepSharedControlsVisibleDuringLyricOpen = computed(
  () =>
    pendingLyricControlsReveal.value ||
    (heroTransitionActive.value && heroTransitionDirection.value === "open"),
);
const sharedControlsVisible = computed(
  () =>
    !isPhoneLandscape.value &&
    (currentPageType.value === "info" ||
      lyricControlsVisible.value ||
      quickActionsOpen.value ||
      keepSharedControlsVisibleDuringLyricOpen.value),
);
const lyricControlsWakeShieldVisible = computed(
  () =>
    !isPhoneLandscape.value &&
    currentPageType.value === "lyric" &&
    !sharedControlsVisible.value &&
    !status.fullQueueOpen &&
    !heroTransitionActive.value,
);

const clearLyricControlsTimer = (): void => {
  if (!lyricControlsTimer) return;
  window.clearTimeout(lyricControlsTimer);
  lyricControlsTimer = 0;
};

const hideLyricControls = (): void => {
  clearLyricControlsTimer();
  lyricControlsVisible.value = false;
};

const armLyricControlsAutoHide = (): void => {
  if (quickActionsOpen.value) return;
  clearLyricControlsTimer();
  lyricControlsTimer = window.setTimeout(hideLyricControls, LYRIC_CONTROLS_AUTO_HIDE_MS);
};

const showLyricControls = (): void => {
  lyricControlsVisible.value = true;
  ignoreControlsClickUntil = Date.now() + 400;
  armLyricControlsAutoHide();
};

const onControlsClickCapture = (event: MouseEvent): void => {
  if (Date.now() < ignoreControlsClickUntil) {
    event.stopPropagation();
    event.preventDefault();
  }
};

const getLyricControlsWakeZoneHeight = (): number => {
  // 用响应式视口高度而非 window.innerHeight：排除区 computed 依赖它，
  // 旋转/窗口尺寸变化后需要重新计算
  const viewportHeight = height.value || window.innerHeight;
  const baseHeight = Math.min(
    LYRIC_CONTROLS_WAKE_ZONE_MAX,
    Math.max(LYRIC_CONTROLS_WAKE_ZONE_MIN, viewportHeight * LYRIC_CONTROLS_WAKE_ZONE_RATIO),
  );
  const safeBottom = getComputedStyle(document.documentElement)
    .getPropertyValue("--android-fullscreen-safe-bottom")
    .trim();
  return baseHeight + (Number.parseFloat(safeBottom) || 0);
};

/**
 * 原生歌词层底部触摸排除高度：跟随当前真正压在歌词区底部的 Web 浮层。
 * 浮层显示时按浮层高度排除；浮层收起到仅剩唤起区时按唤起区高度排除，
 * 否则唤起区上方的歌词行会落在「原生层不放行、WebView 又没有接收者」的死区导致点击无响应；
 * 横屏底栏位于歌词区下方不重叠，无需排除。
 */
const kotlinBottomExclusionPx = computed(() => {
  if (isPhoneLandscape.value) return 0;
  if (sharedControlsVisible.value) return lyricBottomExclusionPx.value;
  if (!lyricControlsWakeShieldVisible.value) return 0;
  return getLyricControlsWakeZoneHeight();
});

const isLyricControlsWakeZone = (event: PointerEvent): boolean => {
  const lyricBody = event.currentTarget as HTMLElement | null;
  const bottom = lyricBody?.getBoundingClientRect().bottom ?? window.innerHeight;
  return event.clientY >= bottom - getLyricControlsWakeZoneHeight();
};

const onLyricPointerDown = (event: PointerEvent): void => {
  const controlsTap = isLyricControlsWakeZone(event);
  lyricPointerStart = {
    x: event.clientX,
    y: event.clientY,
    time: event.timeStamp,
    controlsTap,
  };
  // Kotlin 渲染器的原生排除区已阻止唤醒区 tap 的 seek，
  // 此处再 suppressNextTapSeek 会误伤下一次合法歌词点击
  if (controlsTap && androidLyricRenderMode.value !== "kotlin") lyricRef.value?.suppressTapSeek();
};

const onLyricPointerUp = (event: PointerEvent): void => {
  if (!lyricPointerStart) return;
  const start = lyricPointerStart;
  lyricPointerStart = null;
  const dx = event.clientX - start.x;
  const dy = event.clientY - start.y;
  if (Math.hypot(dx, dy) > LYRIC_CONTROLS_TAP_THRESHOLD) return;
  if (event.timeStamp - start.time > 320) return;
  if (!start.controlsTap) return;
  event.stopPropagation();
  event.preventDefault();
  if (lyricControlsVisible.value) {
    hideLyricControls();
    return;
  }
  // 唤起底栏的这次触摸只负责显示，避免刚出现的控件被同一次手势误触导致闪隐。
  armLyricControlsWakeBlock();
  showLyricControls();
};

const onLyricPointerCancel = (): void => {
  lyricPointerStart = null;
};

const onLyricWakeShieldPointerDown = (event: PointerEvent): void => {
  event.stopPropagation();
  event.preventDefault();
  // Kotlin 渲染器的原生排除区已阻止唤醒区 tap 的 seek，
  // 此处再 suppressNextTapSeek 会误伤下一次合法歌词点击
  if (androidLyricRenderMode.value !== "kotlin") lyricRef.value?.suppressTapSeek();
  lyricWakeShieldPointerStart = {
    id: event.pointerId,
    x: event.clientX,
    y: event.clientY,
    time: event.timeStamp,
  };
  (event.currentTarget as HTMLElement).setPointerCapture?.(event.pointerId);
};

const onLyricWakeShieldPointerUp = (event: PointerEvent): void => {
  if (lyricWakeShieldPointerStart?.id !== event.pointerId) return;
  event.stopPropagation();
  event.preventDefault();
  (event.currentTarget as HTMLElement).releasePointerCapture?.(event.pointerId);
  const start = lyricWakeShieldPointerStart;
  lyricWakeShieldPointerStart = null;
  const dx = event.clientX - start.x;
  const dy = event.clientY - start.y;
  if (Math.hypot(dx, dy) > LYRIC_CONTROLS_TAP_THRESHOLD) return;
  if (event.timeStamp - start.time > 320) return;
  armLyricControlsWakeBlock();
  showLyricControls();
};

const onLyricWakeShieldPointerCancel = (event: PointerEvent): void => {
  if (lyricWakeShieldPointerStart?.id !== event.pointerId) return;
  event.stopPropagation();
  (event.currentTarget as HTMLElement).releasePointerCapture?.(event.pointerId);
  lyricWakeShieldPointerStart = null;
};

const armLyricControlsWakeBlock = (): void => {
  lyricControlsWakeBlocking.value = true;
  window.clearTimeout(lyricControlsWakeBlockTimer);
  lyricControlsWakeBlockTimer = window.setTimeout(releaseLyricControlsWakeBlock, 0);
};

const releaseLyricControlsWakeBlock = (): void => {
  window.clearTimeout(lyricControlsWakeBlockTimer);
  lyricControlsWakeBlockTimer = 0;
  lyricControlsWakeBlocking.value = false;
};

const onLyricControlsInteract = (): void => {
  armLyricControlsAutoHide();
};

const onQuickActionsOpenChange = (value: boolean): void => {
  quickActionsOpen.value = value;
  if (value) {
    lyricControlsVisible.value = true;
    clearLyricControlsTimer();
    return;
  }
  if (currentPageType.value === "lyric" && lyricControlsVisible.value) {
    armLyricControlsAutoHide();
  }
};

interface MobileLyricHostController {
  setCurrentTime: (time: number) => void;
  freeze: () => void;
  resume: () => void;
  refreshLayout: () => void;
  suppressTapSeek: () => void;
}

const lyricRef = ref<MobileLyricHostController | null>(null);
const lyricMounted = ref(false);
const initialLyricTimeMs = ref(0);
let lyricViewportRefreshTimer = 0;
let previewLyricAnchorMs = 0;
let previewLyricAnchorAt = performance.now();

const lyricClockPlaying = computed(() => {
  if (!isAndroidPreview) return isPlaying.value;
  if (status.state === "paused" || status.state === "stopped") return false;
  if (status.state === "playing") return true;
  return isPhoneLandscape.value && hasLyric.value && hasTrack.value && !status.trackLoading;
});

const syncPreviewLyricClock = (positionMs = status.position): void => {
  if (!isAndroidPreview) return;
  previewLyricAnchorMs = Math.max(0, positionMs);
  previewLyricAnchorAt = performance.now();
};

const getLyricClockTime = (fallbackMs = getCurrentTime()): number => {
  if (!isAndroidPreview) return fallbackMs;
  const elapsedMs = lyricClockPlaying.value
    ? (performance.now() - previewLyricAnchorAt) * status.speed
    : 0;
  const durationMs = status.duration > 0 ? status.duration : Number.POSITIVE_INFINITY;
  return Math.min(previewLyricAnchorMs + elapsedMs, durationMs);
};

const { start: startTick, stop: stopTick } = usePlaybackTime((currentMs) => {
  if (!status.trackLoading && !media.lyricLoading) {
    const lyricTimeMs = getLyricClockTime(currentMs);
    lyricRef.value?.setCurrentTime(lyricTimeMs + status.lyricOffsetMs);
  }
});

const activateLyricRenderer = (): void => {
  syncPreviewLyricClock();
  initialLyricTimeMs.value = getLyricClockTime() + status.lyricOffsetMs;
  if (!lyricMounted.value) lyricMounted.value = true;
  window.clearTimeout(lyricViewportRefreshTimer);
  nextTick(() => {
    lyricRef.value?.resume();
    // 避免在 Hero 转场动画开始的同一帧进行同步重排，防止丢帧
    if (!heroTransitionActive.value) {
      lyricRef.value?.refreshLayout();
    }
    lyricViewportRefreshTimer = window.setTimeout(
      () => {
        lyricRef.value?.refreshLayout();
      },
      heroTransitionActive.value ? 600 : 340,
    );
    if (usesNativeKotlinLyricClock.value) stopTick();
    else startTick();
  });
};

watch(pageIndex, (idx) => {
  if (pageTypes.value[idx] !== "lyric") {
    hideLyricControls();
    window.clearTimeout(lyricViewportRefreshTimer);
    if (!isPhoneLandscape.value) {
      lyricRef.value?.freeze();
      stopTick();
    }
  }
  if (pageTypes.value[idx] === "lyric") {
    activateLyricRenderer();
  }
});

// 横屏歌词始终可见，进入横屏时自动挂载歌词并启动时钟
watch(isPhoneLandscape, (landscape) => {
  if (landscape && hasLyric.value) {
    activateLyricRenderer();
  } else if (!landscape && currentPageType.value !== "lyric") {
    lyricRef.value?.freeze();
    stopTick();
  }
});

watch(hasLyric, (value) => {
  if (value && isAndroidPreview && isPhoneLandscape.value) {
    activateLyricRenderer();
    return;
  }
  if (value && lyricMounted.value) {
    initialLyricTimeMs.value = getLyricClockTime() + status.lyricOffsetMs;
  }
});

watch(
  () => media.parsedLyric,
  () => {
    lyricRef.value?.setCurrentTime(getLyricClockTime() + status.lyricOffsetMs);
  },
);

watch(
  () => [status.position, status.state, status.speed] as const,
  ([positionMs]) => {
    syncPreviewLyricClock(positionMs);
  },
);

watch(usesNativeKotlinLyricClock, (usesNativeClock) => {
  if (usesNativeClock) {
    stopTick();
  } else if (lyricMounted.value && (isPhoneLandscape.value || currentPageType.value === "lyric")) {
    startTick();
  }
});

onMounted(() => {
  syncPreviewLyricClock();
  if (isAndroidPreview && isPhoneLandscape.value && hasLyric.value) {
    activateLyricRenderer();
    return;
  }
  if (pageIndex.value === 1) {
    initialLyricTimeMs.value = getLyricClockTime() + status.lyricOffsetMs;
    lyricMounted.value = true;
    nextTick(() => {
      lyricRef.value?.resume();
      if (usesNativeKotlinLyricClock.value) stopTick();
      else startTick();
    });
  }
});

onBeforeUnmount(() => {
  if (rafId) cancelAnimationFrame(rafId);
  window.clearTimeout(heroTransitionTimer);
  clearHeroTransitionFrame();
  window.clearTimeout(lyricViewportRefreshTimer);
  releaseLyricControlsWakeBlock();
  clearLyricControlsTimer();
  resetPointerCloseDrag();
  resetInlineStyles();
  lyricRef.value?.freeze();
  stopTick();
});

const springConfig = computed(() => ({
  mass: settings.lyric.springMass,
  damping: settings.lyric.springDamping,
  stiffness: settings.lyric.springStiffness,
}));

const lyricPageToggleAction = computed<"open" | "close">(() => {
  if (heroTransitionActive.value) {
    return heroTransitionDirection.value === "open" ? "close" : "open";
  }
  return currentPageType.value === "lyric" ? "close" : "open";
});

/**
 * 顶栏左上角的歌词开关（竖屏/横屏统一入口）
 *
 * 竖屏是「封面页 ↔ 歌词页」切页，横屏没有页的概念，改为显示/隐藏右侧歌词列。
 * 无歌词时按钮不渲染，调用方也无需判断，这里再兜一次底避免误切。
 */
const toggleLyricView = (): void => {
  if (!canToggleLyricView()) return;
  armSeekGuard();
  if (isPhoneLandscape.value) {
    void toggleLandscapeLyric();
    return;
  }
  if (lyricPageToggleAction.value === "close") void closeLyricPage();
  else void openLyricPage();
};

/**
 * 切换歌词视图的统一前置判断
 *
 * - 无歌词：没有任何可切换的内容
 * - Hero 转场进行中：此时 pageIndex 已指向目标页，再次点击会反向打断飞行，状态会被拉扯
 * - 播放队列面板展开：点击落在面板外，不该顺手把底下的页面切走
 */
const canToggleLyricView = (): boolean => hasLyric.value && !status.fullQueueOpen;

/** 清掉封面补间留下的内联变换，回到布局几何 */
const clearLandscapeCoverFlip = (): void => {
  const cover = landscapeCoverRef.value;
  if (!cover) return;
  cover.style.transition = "";
  cover.style.transform = "";
  cover.style.transformOrigin = "";
};

/**
 * 横屏切换歌词列：列宽瞬切 + 封面 FLIP 补间
 *
 * 直接给 grid-template-columns 做过渡会让整页（封面位图 + 歌词 Canvas）每帧重新布局，
 * 中低端机上明显掉帧。这里先量出封面当前几何，布局瞬切后再只对 transform 做合成器过渡，
 * 封面因此是「滑过去并顺势放大」，而不是淡出后在新位置硬出现。
 * 信息块的文字宽度跟着列宽变、位置无法用 transform 表达，只能在切换帧整块藏起来再淡入。
 */
const toggleLandscapeLyric = async (): Promise<void> => {
  const cover = landscapeCoverRef.value;
  const coverFrom = cover?.getBoundingClientRect();
  // 同一任务内不会有绘制，因此这里清变换与换布局不会产生可见跳变；连续点击也能从当前位置续接
  clearLandscapeCoverFlip();
  landscapeInfoHidden.value = true;
  showLyric.value = !showLyric.value;
  await nextTick();
  window.clearTimeout(landscapeFlipTimer);
  window.clearTimeout(landscapeInfoTimer);
  cancelAnimationFrame(landscapeFlipFrame);
  landscapeInfoTimer = window.setTimeout(() => {
    landscapeInfoTimer = 0;
    landscapeInfoHidden.value = false;
  }, LANDSCAPE_INFO_REVEAL_DELAY_MS);
  const coverTo = cover?.getBoundingClientRect();
  if (!cover || !coverFrom || !coverTo || !coverTo.width) return;
  // 反向补偿：让封面先停在新布局算出的旧几何上，下一帧再补间到真实几何
  const scale = coverFrom.width / coverTo.width;
  cover.style.transformOrigin = "0 0";
  cover.style.transition = "none";
  cover.style.transform = `translate3d(${coverFrom.left - coverTo.left}px, ${coverFrom.top - coverTo.top}px, 0) scale(${scale})`;
  // 补间期间封面会从歌词列上方掠过，抬高层级免得被歌词文字压住
  landscapeFlipping.value = true;
  void cover.offsetWidth;
  landscapeFlipFrame = requestAnimationFrame(() => {
    landscapeFlipFrame = 0;
    cover.style.transition = LANDSCAPE_COVER_FLIP_TRANSITION;
    cover.style.transform = "translate3d(0, 0, 0) scale(1)";
    landscapeFlipTimer = window.setTimeout(() => {
      landscapeFlipTimer = 0;
      clearLandscapeCoverFlip();
      landscapeFlipping.value = false;
    }, LANDSCAPE_COVER_FLIP_MS + 60);
  });
};

/** 切页或转场后的一小段时间内忽略歌词 tap-seek：此时点击意图是切页/点控件 */
const SEEK_GUARD_MS = 380;
let seekGuardUntil = 0;

/** 推迟 tap-seek 生效窗口（切页、进入/退出歌词页时调用） */
const armSeekGuard = (): void => {
  seekGuardUntil = Date.now() + SEEK_GUARD_MS;
};

/** 歌词行点击跳转：窗口内或转场中直接忽略，其余交给播放器 */
const onLyricSeek = (time: number): void => {
  if (heroTransitionActive.value || Date.now() < seekGuardUntil) return;
  player.seek(time);
};

/** 点封面切换歌词：必须已有解析结果，避免加载中误触 */
const toggleLyricByCover = (): void => {
  if (!canToggleLyricView()) return;
  if (isPhoneLandscape.value) {
    void toggleLandscapeLyric();
    return;
  }
  armSeekGuard();
  if (currentPageType.value === "lyric") void closeLyricPage();
  else void openLyricPage();
};

watch(
  () => [
    settings.lyric.fontSize,
    settings.lyric.fontSizeLandscape,
    settings.lyric.fontWeight,
    settings.lyric.fontFamily,
  ],
  () => {
    nextTick(() => lyricRef.value?.refreshLayout());
  },
);
</script>

<template>
  <div
    ref="mobileStart"
    class="full-player-mobile"
    :class="{ 'pad-portrait': isPadPortrait, 'phone-landscape': isPhoneLandscape }"
    :style="{
      '--page-count': totalPages,
      '--landscape-cover-offset-x': `${settings.lyric.landscapeCoverOffsetX}px`,
      '--landscape-lyric-padding-x': `${settings.lyric.landscapeLyricPaddingX}px`,
    }"
    :data-orientation-phase="orientationPhase"
    :data-hero-close="heroTransitionActive && heroTransitionDirection === 'close'"
  >
    <div
      class="mobile-top-bar"
      :class="{ 'is-ui-hidden': uiHidden, 'is-lyric-open': isPhonePortraitLyricOpen }"
    >
      <div class="top-bar-left">
        <!-- 纯净歌词切换（对齐参考项目 PlayerMenu 的 TextPlay 图标） -->
        <!-- 统一的歌词开关：竖屏切「封面页/歌词页」，横屏显示/隐藏歌词列；无歌词时不渲染 -->
        <div
          v-if="hasLyric"
          class="menu-icon lyric-view-toggle"
          :class="{
            open: isPhoneLandscape ? landscapeLyricVisible : lyricPageToggleAction === 'open',
          }"
          :aria-label="lyricPageToggleAction === 'close' ? '返回封面页' : '查看歌词'"
          @click="toggleLyricView"
        >
          <IconLucideTextQuote :size="22" />
        </div>
      </div>
      <div class="top-bar-right">
        <div
          v-if="canEnterImmersive || canExitLandscape || isImmersiveLandscape"
          class="menu-icon top-bar-fullscreen-button"
          @click="canExitLandscape || isImmersiveLandscape ? onExitImmersive() : onEnterImmersive()"
        >
          <IconLucideMinimize v-if="canExitLandscape || isImmersiveLandscape" :size="22" />
          <IconLucideFullscreen v-else :size="22" />
        </div>
        <div class="menu-icon top-bar-collapse-button" @click="onTopBarCollapse">
          <IconLucideChevronDown :size="22" />
        </div>
      </div>
    </div>

    <!-- 手机横屏手动隐藏底栏后的轻触恢复拦截层 -->
    <div v-if="canHideUi && uiHidden" class="ui-restore-shield" @pointerdown="onTapRestoreUi" />

    <OrientationOverlay />

    <div
      ref="dragHandleRef"
      class="drag-close-handle"
      :style="dragHandleStyle"
      aria-hidden="true"
      @pointerdown="onClosePointerDown"
      @pointermove="onClosePointerMove"
      @pointerup="onClosePointerEnd"
      @pointercancel="onClosePointerCancel"
    />

    <BottomSpectrum
      v-if="isPhoneLandscape && settings.player.enableSpectrum"
      :show="isPlaying"
      :height="72"
    />

    <!-- 手机横屏：左右分栏布局 -->
    <!-- 歌词列不可见时（无歌词 / 手动隐藏）收起右栏，封面与信息水平居中，与底部播放按钮同轴 -->
    <div
      v-if="isPhoneLandscape"
      class="landscape-layout"
      :class="{ 'no-lyric': !landscapeLyricVisible, 'is-flipping': landscapeFlipping }"
    >
      <!-- 左：封面 + 歌曲信息 -->
      <div class="landscape-left">
        <div
          ref="landscapeCoverRef"
          class="landscape-cover"
          :class="{ 'is-tappable': hasLyric }"
          data-stagger="cover"
          @click="toggleLyricByCover"
        >
          <PlayerCover />
        </div>
        <div
          class="landscape-info"
          :class="{ 'is-hidden': landscapeInfoHidden }"
          data-stagger="title"
        >
          <div class="landscape-name text-hidden">{{ media.track?.title }}</div>
          <!-- 副信息：有歌词时竖排（空间够），无歌词/隐藏歌词时同行并列，避免占满纵向空间 -->
          <div class="landscape-meta">
            <div class="landscape-ar-line text-hidden">
              <IconLucideUser :size="14" />
              <span class="ar text-hidden">
                {{ media.track?.artists.map((a) => a.name).join(" / ") }}
              </span>
            </div>
            <span v-if="media.track?.album?.name" class="landscape-meta-sep">·</span>
            <div v-if="media.track?.album?.name" class="landscape-album-line text-hidden">
              <IconLucideDisc3 :size="14" />
              <span class="album text-hidden">{{ media.track.album.name }}</span>
            </div>
          </div>
        </div>
      </div>

      <!-- 右：歌词 -->
      <div class="landscape-right" :class="{ 'is-queue-open': status.fullQueueOpen }">
        <div
          class="lyric-body landscape-lyric-body"
          data-stagger="lyric"
          :style="{
            fontSize: `${settings.lyric.fontSizeLandscape}px`,
            fontWeight: String(settings.lyric.fontWeight),
            fontFamily: settings.lyric.fontFamily || undefined,
          }"
        >
          <AMLLLyrics
            v-if="lyricMounted && hasLyric && settings.lyric.engine === 'amll'"
            ref="lyricRef"
            :lyric-lines="media.parsedLyric"
            :initial-time="initialLyricTimeMs"
            :time-offset-ms="status.lyricOffsetMs"
            :playing="lyricClockPlaying"
            :align-position="settings.lyric.alignPosition"
            :word-fade-width="settings.lyric.wordFadeWidth"
            :hide-passed-lines="settings.lyric.hidePassedLines"
            :enable-blur="settings.lyric.enableBlur"
            :show-translation="settings.lyric.showTranslation"
            :show-romanization="settings.lyric.showRomanization"
            :show-word-romanization="settings.lyric.showWordRomanization"
            @seek="onLyricSeek($event)"
          />
          <AndroidMainLyricHost
            v-else-if="lyricMounted && hasLyric"
            ref="lyricRef"
            :lyric-lines="media.parsedLyric"
            :initial-time="initialLyricTimeMs"
            :playing="lyricClockPlaying"
            :font-weight="settings.lyric.fontWeight"
            :font-family="settings.lyric.fontFamily"
            :align-position="settings.lyric.alignPosition"
            :word-fade-width="settings.lyric.wordFadeWidth"
            :spring-config="springConfig"
            :inactive-alpha="settings.lyric.inactiveAlpha"
            :hide-passed-lines="settings.lyric.hidePassedLines"
            :enable-blur="settings.lyric.enableBlur"
            :enable-word-highlight="settings.lyric.enableWordHighlight"
            :enable-float-animation="settings.lyric.enableFloatAnimation"
            :enable-emphasize-effect="settings.lyric.enableEmphasizeEffect"
            :show-translation="settings.lyric.showTranslation"
            :show-romanization="settings.lyric.showRomanization"
            :enable-hdr="settings.lyric.enableHdr"
            :unlock-fps-limit="settings.system.androidLyric.unlockFpsLimit"
            :render-mode="androidLyricRenderMode"
            :bottom-exclusion-height-px="0"
            :visible="lyricRendererVisible && !pickerOpen && !quickActionsOpen"
            :interactive="lyricRendererInteractive"
            @seek="onLyricSeek($event)"
          />
          <div
            v-else-if="lyricMounted && !hasLyric"
            class="w-full h-full flex items-center justify-center text-cover/30"
          >
            暂无歌词
          </div>
        </div>
        <Transition name="landscape-queue">
          <div
            v-if="status.fullQueueOpen"
            class="landscape-queue-panel"
            data-no-page-swipe
            @pointerdown.stop
            @pointermove.stop
            @pointerup.stop
            @touchstart.stop.passive
            @touchmove.stop.passive
            @touchend.stop.passive
          >
            <QueuePanel @close="status.fullQueueOpen = false" />
          </div>
        </Transition>
      </div>
    </div>

    <!-- 横屏底栏：进度条 + 控制按钮（对齐参考项目 PlayerControl 三列 grid） -->
    <div
      v-if="isPhoneLandscape"
      class="landscape-controls"
      :class="uiHidden ? 'is-ui-hidden' : ''"
      data-no-page-swipe
      data-stagger="control"
    >
      <div class="landscape-control-left">
        <!-- 喜欢歌曲 -->
        <div
          class="menu-icon"
          :class="{ disabled: !hasTrack }"
          @click="hasTrack && fav.toggle(media.track)"
        >
          <IconFavorite v-if="fav.isLiked(media.track)" :size="22" />
          <IconFavoriteOutline v-else :size="22" />
        </div>
        <!-- 快捷操作菜单（频谱/AMLL/动态封面/逐词等） -->
        <QuickActionsMenu variant="control" cover landscape />
        <!-- 隐藏界面 -->
        <div v-if="canHideUi" class="menu-icon" aria-label="隐藏界面" @click="onHideUi">
          <IconLucideEyeOff :size="22" />
        </div>
      </div>
      <div class="landscape-control-center">
        <div class="landscape-buttons">
          <div
            class="btn-icon"
            @click="
              fmMode
                ? player.dislikeFmTrack()
                : heartMode
                  ? player.exitHeartMode()
                  : player.toggleShuffleMode()
            "
          >
            <IconLucideHeartOff v-if="fmMode" :size="20" />
            <IconSpHeartMode v-else-if="heartMode" :size="20" />
            <IconLucideShuffle v-else-if="shuffleMode === 'on'" :size="20" />
            <IconSpPlayOrder v-else :size="20" />
          </div>
          <div
            class="btn-icon"
            :class="{ disabled: !media.track || fmMode }"
            @click="player.prevTrack()"
          >
            <IconLucideSkipBack :size="26" />
          </div>
          <div
            class="btn-icon play-pause"
            :class="{ disabled: !media.track && !isLoading, loading: isLoading }"
            @click="player.togglePlay()"
          >
            <IconLucidePause v-if="isPlaying" :size="28" />
            <IconLucidePlay v-else :size="28" />
          </div>
          <div class="btn-icon" :class="{ disabled: !media.track }" @click="player.nextTrack(true)">
            <IconLucideSkipForward :size="26" />
          </div>
          <div class="btn-icon" :class="{ disabled: fmMode }" @click="player.cycleRepeatMode()">
            <IconLucideInfinity v-if="fmMode" :size="20" />
            <IconLucideRepeat1 v-else-if="repeatMode === 'one'" :size="20" />
            <IconLucideRepeat v-else :size="20" />
          </div>
        </div>
        <div class="landscape-progress">
          <span class="landscape-time-text">{{ formatTime(position) }}</span>
          <WavySeekBar
            v-if="settings.appearance.wavyProgressBar"
            :model-value="position"
            :min="0"
            :max="duration"
            :step="100"
            :playing="lyricClockPlaying"
            :height="8"
            :stroke-width="3"
            :wavelength="24"
            :amplitude="3.2"
            :wave-speed="28"
            active-color="rgb(var(--s-cover))"
            inactive-color="rgb(var(--s-cover) / 0.25)"
            thumb-color="rgb(var(--s-cover))"
            class="flex-1"
            @drag-end="onSeekDragEnd"
          />
          <SSlider
            v-else
            :model-value="position"
            :min="0"
            :max="duration"
            :step="100"
            :track-height="3"
            :thumb-size="10"
            cover
            class="flex-1"
            @drag-end="onSeekDragEnd"
          />
          <span class="landscape-time-text">
            -{{ formatTime(Math.max(duration - position, 0)) }}
          </span>
        </div>
      </div>
      <div class="landscape-control-right">
        <QualityControl :cover="true" />
        <SPopover
          v-model:open="landscapeVolumePopoverOpen"
          trigger="click"
          side="top"
          align="center"
          :side-offset="10"
          cover
          content-class="!p-0"
        >
          <template #trigger>
            <div class="menu-icon" aria-label="音量" @wheel.prevent="onLandscapeVolumeWheel">
              <IconLucideVolumeX v-if="volumePercent === 0" :size="22" />
              <IconLucideVolume1 v-else-if="volumePercent < 50" :size="22" />
              <IconLucideVolume2 v-else :size="22" />
            </div>
          </template>
          <div class="landscape-volume-panel" @wheel.prevent="onLandscapeVolumeWheel">
            <div class="landscape-volume-slider">
              <SSlider
                :model-value="status.volume"
                :min="0"
                :max="1"
                :step="0.01"
                :thumb-size="15"
                :track-height="5"
                cover
                vertical
                @change="player.setVolume($event)"
              />
            </div>
            <button class="landscape-volume-value" type="button" @click="toggleLandscapeMute">
              {{ volumePercent }}%
            </button>
          </div>
        </SPopover>
        <div
          v-if="!fmMode"
          class="menu-icon landscape-queue-trigger"
          :class="{ open: status.fullQueueOpen }"
          aria-label="播放列表"
          @click="status.fullQueueOpen = !status.fullQueueOpen"
        >
          <IconLucideListMusic :size="22" />
          <span v-if="queueLength > 0" class="landscape-queue-badge">
            {{ landscapeQueueBadgeText }}
          </span>
        </div>
      </div>
    </div>

    <!-- 手机竖屏：滑动双页布局 -->
    <div
      v-if="!isPhoneLandscape"
      class="mobile-pages"
      :class="{
        'transition-none': pageTransitionDisabled,
        'lyric-sheet-open': isPhonePortraitLyricOpen,
        'lyric-hero-active': heroTransitionActive,
        'lyric-hero-open': heroTransitionActive && heroTransitionDirection === 'open',
        'lyric-hero-close': heroTransitionActive && heroTransitionDirection === 'close',
      }"
    >
      <div class="mobile-page info-page" :class="{ 'info-compact': infoCompact }">
        <div class="cover-region" :class="{ 'is-tappable': hasLyric }" @click="toggleLyricByCover">
          <div ref="infoCoverRef" class="cover-shell">
            <PlayerCover />
          </div>
        </div>

        <div class="info-controls">
          <div ref="infoSongDataRef" class="song-data" :class="{ 'meta-hidden': !infoMetaVisible }">
            <PlayerData ref="infoPlayerDataRef" align="center" />
          </div>
        </div>
      </div>

      <div v-if="hasLyric" class="mobile-page lyric-page">
        <div class="lyric-header">
          <!-- 歌词页头部整块可点（封面 + 标题 + 歌手）：返回封面页，与顶栏开关行为一致 -->
          <div
            class="lyric-track-info"
            :class="{ 'is-tappable': hasLyric }"
            @click="toggleLyricByCover"
          >
            <div ref="lyricCoverRef" class="lyric-cover">
              <SImg :src="lyricCoverSrc" class="size-full object-cover" decoding="async" />
            </div>
            <div class="lyric-title-block min-w-0 flex-1 flex flex-col items-start">
              <div class="max-w-full flex flex-col items-start">
                <div
                  ref="lyricTitleRef"
                  class="truncate text-[18px] leading-tight font-semibold text-cover mb-[2px] max-w-full"
                >
                  {{ media.track?.title }}
                </div>
                <div ref="lyricArtistRef" class="truncate text-[13px] text-cover/60 max-w-full">
                  {{ media.track?.artists.map((a) => a.name).join(" / ") }}
                </div>
              </div>
            </div>
          </div>
          <SButton
            type="cover"
            variant="ghost"
            circle
            :size="48"
            class="shrink-0 ml-3"
            @click="fav.toggle(media.track)"
          >
            <template #icon>
              <IconFavorite v-if="fav.isLiked(media.track)" class="size-7" />
              <IconFavoriteOutline v-else class="size-7" />
            </template>
          </SButton>
        </div>

        <div
          class="lyric-body"
          :style="{
            /* 手机端使用 vmin 缩放（/ 430 * 100vmin），
               保证竖屏/横屏物理大小一致，防止横屏压缩成一条线；
               不加 clamp 上限——与桌面端行为一致。 */
            fontSize: settings.lyric.adaptiveFontSize
              ? `calc(${settings.lyric.fontSize} / 430 * 100vmin)`
              : `${settings.lyric.fontSize}px`,
            fontWeight: String(settings.lyric.fontWeight),
            fontFamily: settings.lyric.fontFamily || undefined,
          }"
          @pointerdown="onLyricPointerDown"
          @pointerup="onLyricPointerUp"
          @pointercancel="onLyricPointerCancel"
        >
          <AMLLLyrics
            v-if="lyricMounted && hasLyric && settings.lyric.engine === 'amll'"
            ref="lyricRef"
            :lyric-lines="media.parsedLyric"
            :initial-time="initialLyricTimeMs"
            :playing="lyricClockPlaying"
            :align-position="settings.lyric.alignPosition"
            :word-fade-width="settings.lyric.wordFadeWidth"
            :hide-passed-lines="settings.lyric.hidePassedLines"
            :enable-blur="settings.lyric.enableBlur"
            :show-translation="settings.lyric.showTranslation"
            :show-romanization="settings.lyric.showRomanization"
            :show-word-romanization="settings.lyric.showWordRomanization"
            @seek="onLyricSeek($event)"
          />
          <AndroidMainLyricHost
            v-else-if="lyricMounted && hasLyric"
            ref="lyricRef"
            :lyric-lines="media.parsedLyric"
            :initial-time="initialLyricTimeMs"
            :time-offset-ms="status.lyricOffsetMs"
            :playing="isPlaying"
            :font-weight="settings.lyric.fontWeight"
            :font-family="settings.lyric.fontFamily"
            :align-position="settings.lyric.alignPosition"
            :word-fade-width="settings.lyric.wordFadeWidth"
            :spring-config="springConfig"
            :inactive-alpha="settings.lyric.inactiveAlpha"
            :hide-passed-lines="settings.lyric.hidePassedLines"
            :enable-blur="settings.lyric.enableBlur"
            :enable-word-highlight="settings.lyric.enableWordHighlight"
            :enable-float-animation="settings.lyric.enableFloatAnimation"
            :enable-emphasize-effect="settings.lyric.enableEmphasizeEffect"
            :enable-word-block-segmentation="enableWordBlockSegmentation"
            :show-translation="settings.lyric.showTranslation"
            :show-romanization="settings.lyric.showRomanization"
            :enable-hdr="settings.lyric.enableHdr"
            :unlock-fps-limit="settings.system.androidLyric.unlockFpsLimit"
            :render-mode="androidLyricRenderMode"
            :bottom-exclusion-height-px="kotlinBottomExclusionPx"
            :visible="lyricRendererVisible && !pickerOpen"
            :interactive="lyricRendererInteractive"
            :touch-exclusion-selector="lyricTouchExclusionSelector"
            :kotlin-align-offset="0.1"
            @seek="onLyricSeek($event)"
          />
        </div>
      </div>

      <div
        v-if="heroTransitionActive || heroLayerConcealed"
        class="lyric-hero-layer"
        :class="{ 'is-concealed': heroLayerConcealed }"
        aria-hidden="true"
      >
        <div
          ref="heroCoverLayerRef"
          class="lyric-hero-cover"
          :style="heroCoverLayerStyle"
          @transitionend="onHeroCoverTransitionEnd"
        />
        <div class="lyric-hero-song-data" :class="[`state-${heroSongState}`, heroSongState]">
          <div ref="heroTitleRef" class="lyric-hero-title truncate" :style="heroTitleStyle">
            {{ media.track?.title }}
          </div>
          <div ref="heroArtistRef" class="lyric-hero-artist" :style="heroArtistStyle">
            <!-- 麦克风图标只存在于信息页那一行，飞向歌词页时渐隐，文本随之左移 -->
            <span class="lyric-hero-artist-icon">
              <IconLucideMic class="shrink-0 translate-y-px text-cover/40" />
            </span>
            <span class="lyric-hero-artist-text truncate">
              {{ media.track?.artists.map((a) => a.name).join(" / ") }}
            </span>
          </div>
        </div>
      </div>
    </div>

    <div
      v-if="lyricControlsWakeShieldVisible"
      class="lyric-controls-wake-shield"
      aria-hidden="true"
      @pointerdown="onLyricWakeShieldPointerDown"
      @pointerup="onLyricWakeShieldPointerUp"
      @pointercancel="onLyricWakeShieldPointerCancel"
      @click.stop.prevent
    />

    <Transition name="lyric-controls">
      <div
        v-if="sharedControlsVisible"
        class="lyric-floating-controls shared-player-controls"
        :class="{
          'is-ui-hidden': uiHidden,
          'is-wake-blocking': currentPageType === 'lyric' && lyricControlsWakeBlocking,
          'is-transition-locking':
            currentPageType === 'lyric' && keepSharedControlsVisibleDuringLyricOpen,
        }"
        data-no-page-swipe
        @pointerdown.stop="currentPageType === 'lyric' && onLyricControlsInteract()"
        @pointermove.stop
        @pointerup.stop
        @pointercancel.stop
        @touchstart.stop.passive
        @touchmove.stop.passive
        @touchend.stop.passive
        @touchcancel.stop.passive
        @mousedown.stop
        @mouseup.stop
        @click.capture="currentPageType === 'lyric' && onControlsClickCapture($event)"
        @click.stop="currentPageType === 'lyric' && onLyricControlsInteract()"
      >
        <div class="lyric-floating-actions">
          <SButton
            v-if="media.track?.source === 'local' || media.track?.source === 'netease'"
            type="cover"
            variant="ghost"
            circle
            :size="40"
            @click.stop="media.track && openPicker([media.track])"
          >
            <template #icon><IconLucideListPlus :size="22" /></template>
          </SButton>
          <QuickActionsMenu
            variant="mobile"
            :tablet="isAndroidTablet"
            @update:open="onQuickActionsOpenChange"
          />
        </div>

        <div class="lyric-floating-progress">
          <WavySeekBar
            v-if="settings.appearance.wavyProgressBar"
            :model-value="position"
            :min="0"
            :max="duration"
            :step="100"
            :playing="isPlaying"
            :height="14"
            :stroke-width="5"
            :wavelength="28"
            :amplitude="4.5"
            :wave-speed="28"
            active-color="rgb(var(--s-cover))"
            inactive-color="rgb(var(--s-cover) / 0.24)"
            thumb-color="rgb(var(--s-cover))"
            class="w-full"
            @drag-start="currentPageType === 'lyric' && onLyricControlsInteract()"
            @change="currentPageType === 'lyric' && onLyricControlsInteract()"
            @drag-end="onSeekDragEnd"
          />
          <SSlider
            v-else
            :model-value="position"
            :min="0"
            :max="duration"
            :step="100"
            :track-height="4"
            :thumb-size="14"
            cover
            class="w-full"
            @drag-start="currentPageType === 'lyric' && onLyricControlsInteract()"
            @change="currentPageType === 'lyric' && onLyricControlsInteract()"
            @drag-end="onSeekDragEnd"
          />
          <div class="lyric-floating-time-row">
            <span>{{ formatTime(position) }}</span>
            <span>-{{ formatTime(Math.max(duration - position, 0)) }}</span>
          </div>
        </div>

        <!-- 控制行：♥ / 上一首 / 播放 / 下一首 / 队列 同处一行，等距分布并与底边对齐 -->
        <div class="lyric-control-row">
          <SButton
            type="cover"
            variant="ghost"
            circle
            :size="44"
            :disabled="!hasTrack"
            @click.stop="hasTrack && fav.toggle(media.track)"
          >
            <template #icon>
              <IconFavorite v-if="fav.isLiked(media.track)" :size="22" />
              <IconFavoriteOutline v-else :size="22" />
            </template>
          </SButton>
          <SButton
            type="cover"
            variant="ghost"
            circle
            :size="56"
            :disabled="!media.track || fmMode"
            @click.stop="player.prevTrack()"
          >
            <template #icon><IconLucideSkipBack :size="32" /></template>
          </SButton>

          <SButton
            type="cover"
            variant="ghost"
            circle
            :size="70"
            :loading="isLoading"
            :disabled="!media.track && !isLoading"
            @click.stop="player.togglePlay()"
          >
            <template #icon>
              <IconLucidePause v-if="isPlaying" :size="42" />
              <IconLucidePlay v-else :size="42" />
            </template>
          </SButton>

          <SButton
            type="cover"
            variant="ghost"
            circle
            :size="56"
            :disabled="!media.track"
            @click.stop="player.nextTrack(true)"
          >
            <template #icon><IconLucideSkipForward :size="32" /></template>
          </SButton>
          <!-- 队列：与其它控制同一行同一风格（去胶囊底），点击展开播放列表 -->
          <button
            v-if="!fmMode"
            class="mobile-queue-trigger"
            :class="{ open: status.fullQueueOpen }"
            type="button"
            aria-label="播放列表"
            @click.stop="status.fullQueueOpen = !status.fullQueueOpen"
          >
            <IconLucideListMusic :size="22" />
            <span v-if="queueLength > 0" class="landscape-queue-badge">
              {{ landscapeQueueBadgeText }}
            </span>
          </button>
        </div>
      </div>
    </Transition>

    <Transition name="landscape-queue">
      <div
        v-if="!isPhoneLandscape && status.fullQueueOpen"
        class="mobile-queue-panel"
        data-no-page-swipe
        @pointerdown.stop
        @pointermove.stop
        @pointerup.stop
        @pointercancel.stop
        @touchstart.stop.passive
        @touchmove.stop.passive
        @touchend.stop.passive
        @touchcancel.stop.passive
        @mousedown.stop
        @mouseup.stop
        @click.stop
      >
        <QueuePanel compact @close="status.fullQueueOpen = false" />
      </div>
    </Transition>
  </div>
  <PlaylistPickerDialog v-model:open="pickerOpen" :mode="pickerMode" :tracks="pickerTracks" />
</template>

<style scoped>
.full-player-mobile {
  position: relative;
  width: 100%;
  height: 100%;
  overflow: hidden;
  touch-action: pan-y;
}

.mobile-top-bar {
  position: absolute;
  inset: 0 0 auto;
  height: calc(48px + var(--mobile-safe-top, var(--safe-area-top, 0px)));
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: var(--mobile-safe-top, var(--safe-area-top, 0px)) 16px 0;
  z-index: 30;
  pointer-events: none;
}

.mobile-top-bar .s-button {
  pointer-events: auto;
}

.mobile-top-bar .top-bar-left,
.mobile-top-bar .top-bar-right > .menu-icon {
  transition:
    opacity 0.3s ease,
    background-color 0.3s,
    transform 0.3s;
}

/* 歌词页只保留右侧的「全屏/收起」：左侧歌词开关是唯一入口，必须常驻，全屏也照旧可用 */
.mobile-top-bar.is-lyric-open
  .top-bar-right
  > .menu-icon:not(.top-bar-collapse-button):not(.top-bar-fullscreen-button) {
  opacity: 0;
  pointer-events: none;
}

.mobile-top-bar-placeholder {
  width: 40px;
  height: 40px;
}

/* 手动隐藏播放页元信息：顶栏、横屏底栏、平板浮动控制区淡出并放弃事件 */
.mobile-top-bar.is-ui-hidden,
.landscape-controls.is-ui-hidden,
.lyric-floating-controls.is-ui-hidden,
.lyric-floating-controls.is-ui-hidden > * {
  opacity: 0;
  pointer-events: none;
}

/* 隐藏 UI 后的全屏轻触恢复拦截层 */
.ui-restore-shield {
  position: absolute;
  inset: 0;
  z-index: 250;
  cursor: default;
  pointer-events: auto;
  touch-action: manipulation;
}

.drag-close-handle {
  position: absolute;
  z-index: 20;
  touch-action: none;
}

.mobile-pages {
  position: relative;
  z-index: 1;
  display: grid;
  grid-template-columns: 1fr;
  grid-template-rows: 1fr;
  height: 100%;
}

.mobile-pages.lyric-sheet-open {
}

.mobile-page {
  position: relative;
  height: 100%;
  min-width: 0;
  pointer-events: auto;
  grid-area: 1 / 1;
}

.info-page {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 0 20px calc(24px + var(--mobile-safe-bottom, var(--android-fullscreen-safe-bottom, 0px)));
  transition:
    transform 0.5s cubic-bezier(0.25, 1, 0.5, 1),
    opacity 0.32s ease;
}

.lyric-sheet-open .info-page {
  transform: translate3d(0, -16px, 0);
  opacity: 0;
  pointer-events: none;
}

/* hero 转场期间 info-page 保持原位不淡出，底栏持续可见被歌词页底栏直接覆盖 */
.lyric-hero-active .info-page {
  transform: none !important;
  opacity: 1 !important;
  pointer-events: auto !important;
}

.info-controls {
  position: absolute;
  right: 20px;
  /* 底部悬浮控件的操作行位于其内边距 64px 之后，因此这里只需让开「高度 - 64px」，
     再留一行文字余量；取太大会把信息块顶到封面上 */
  bottom: calc(
    clamp(240px, 29vh, 300px) +
      var(--mobile-safe-bottom, var(--android-fullscreen-safe-bottom, 0px))
  );
  left: 20px;
  z-index: 10;
  display: flex;
  flex-direction: column;
  pointer-events: auto;
}

.cover-region {
  display: flex;
  width: 100%;
  min-height: clamp(200px, calc(var(--page-zoom-100vh, 100vh) * 0.38), 340px);
  margin-top: calc(52px + var(--mobile-safe-top, var(--safe-area-top, 0px)));
  margin-bottom: 18px;
  flex-shrink: 0;
  align-items: center;
  justify-content: center;
}

.cover-shell {
  position: relative;
  width: clamp(240px, 72vw, 380px);
}

.lyric-sheet-open .cover-shell {
  opacity: 0;
}

.lyric-hero-active .cover-shell {
  opacity: 0;
}

.song-data {
  position: relative;
  z-index: 10;
  width: 100%;
  margin-bottom: 24px;
  pointer-events: auto;
}

/* 信息过多时收紧排版：字号与行距同步下调、封面略缩，保证标题与封面之间始终有间距。
   阈值由 measureInfoCompact() 依据实测间距切换，带迟滞避免抖动。 */
.info-page.info-compact {
  --song-data-font: clamp(11px, calc(12 / 1080 * var(--page-zoom-100vh, 100vh)), 14px);
}

.info-page.info-compact .cover-region {
  margin-bottom: 12px;
}

.info-page.info-compact .cover-shell {
  width: clamp(200px, 60vw, 300px);
}

.info-page.info-compact .song-data :deep(> div) {
  gap: 0.3em;
}

/* 兜底截断高度由 measureInfoCompact() 实测写入：紧凑排版下若仍放不下，裁掉溢出的次要行。
   标题是信息块的第一行，永远不会被裁，也不会越过封面顶部。 */
.info-page.info-compact .song-data {
  max-height: var(--song-data-max-height, none);
  overflow: hidden;
}

/* 非 Hero 行（注释/元信息标签/专辑/播放来源）与 Hero 飞行同长淡入：
   返回时渐变出现。但在打开歌词页时（lyric-hero-open），为了避免与飞行的标题/歌手重叠残影，瞬间消失。 */
.song-data :deep(> div > :not(.song-data-hero-row)) {
  transition:
    opacity 0.5s cubic-bezier(0.25, 1, 0.5, 1),
    transform 0.5s cubic-bezier(0.25, 1, 0.5, 1);
}

.song-data.meta-hidden :deep(> div > :not(.song-data-hero-row)) {
  opacity: 0;
  transform: translate3d(0, -4px, 0);
}

.lyric-hero-open .song-data.meta-hidden :deep(> div > :not(.song-data-hero-row)) {
  transition: none;
}

/* Hero 期例外：标题/歌手由浮层精确接管，其余行留在文档流里随转场淡出 */
.lyric-sheet-open:not(.lyric-hero-active) .song-data {
  opacity: 0;
}

/* 浮层飞行的两行必须瞬时让位：换成淡出会与浮层重影成双层标题/歌手 */
.lyric-hero-active .song-data :deep(> div > .song-data-hero-row) {
  opacity: 0;
}

.info-actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 4px;
  width: 100%;
  margin-bottom: 12px;
  pointer-events: auto;
}

.progress-region {
  position: relative;
  z-index: 10;
  display: flex;
  width: 100%;
  flex-direction: column;
  gap: 8px;
  padding: 0 16px;
  margin-bottom: 24px;
  pointer-events: auto;
}

.controls-region {
  position: relative;
  z-index: 10;
  display: flex;
  width: 100%;
  align-items: center;
  justify-content: space-between;
  padding: 0 8px;
  pointer-events: auto;
}

.lyric-page {
  position: absolute;
  inset: 0;
  /* 未展开时整页透明但仍在文档里，必须放弃指针事件，否则会盖在封面页上方吃掉所有点击 */
  pointer-events: none;
  display: flex;
  flex-direction: column;
  width: 100% !important;
  padding: calc(44px + var(--mobile-safe-top, var(--safe-area-top, 0px))) 20px
    calc(24px + var(--mobile-safe-bottom, var(--android-fullscreen-safe-bottom, 0px)));
  overflow: hidden;
  z-index: 10;
  background:
    radial-gradient(circle at 50% 0%, rgb(var(--s-cover) / 0.18), transparent 42%),
    linear-gradient(
      180deg,
      rgb(var(--s-surface) / 0.28) 0%,
      rgb(var(--s-surface) / 0.08) 56%,
      rgb(var(--s-surface) / 0.18) 100%
    );
  opacity: 0;
  pointer-events: none;
  transition: opacity 0.42s cubic-bezier(0.22, 1, 0.36, 1);
  contain: paint;
}

.lyric-sheet-open .lyric-page {
  opacity: 1;
  pointer-events: auto;
}

.lyric-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  height: 74px;
  margin-bottom: 20px;
  opacity: 0;
  /* 与 Hero 落地对齐：飞行期间保持隐藏，落地前 140ms 开始淡入，和浮层淡出交叉 */
  transition: opacity 0.2s ease 360ms;
}

.lyric-sheet-open .lyric-header {
  opacity: 1;
}

.lyric-track-info {
  display: flex;
  min-width: 0;
  flex: 1;
  align-items: center;
  gap: 16px;
}

.lyric-cover {
  width: 50px;
  height: 50px;
  flex-shrink: 0;
  overflow: hidden;
  border-radius: 6px;
  box-shadow: 0 8px 24px rgb(0 0 0 / 0.18);
}

/* 可点封面（竖屏封面 / 歌词页小封面 / 横屏封面）：有歌词时才提示可点 */
.is-tappable {
  cursor: pointer;
}

.lyric-sheet-open .lyric-cover,
.lyric-sheet-open .lyric-title-block {
  opacity: 1;
}

.lyric-hero-active .lyric-cover,
.lyric-hero-active .lyric-title-block {
  opacity: 0;
}

.lyric-hero-layer {
  position: fixed;
  inset: 0;
  z-index: 120;
  pointer-events: none;
}

.lyric-hero-layer.is-concealed {
  /* 落地交接用熄灭而不是淡出：叠化会让两套渲染在同一帧同时可见，落地瞬间看起来就是「闪」 */
  opacity: 0;
  pointer-events: none;
}

.lyric-hero-cover {
  overflow: hidden;
  border-radius: 32px;
  background-color: rgb(var(--s-cover) / 0.08);
  background-position: center;
  background-repeat: no-repeat;
  background-size: cover;
  box-shadow: 0 0 20px 10px rgba(0, 0, 0, 0.1);
  will-change: left, top, width, height, transform, border-radius;
  transform: translateZ(0);
}

.lyric-hero-song-data {
  /* PlayerData 的标题 2em / 歌手 1.2em / 行距 0.5em 均基于它的基数字号，这里镜像同一表达式 */
  --hero-base-font: clamp(12px, calc(14 / 1080 * var(--page-zoom-100vh, 100vh)), 16px);
}

/* 两行直接采用绝对定位，由 JS 注入 `transform: scale` / `translate` 进行 FLIP 动画，避免布局抖动 */
.lyric-hero-title,
.lyric-hero-artist {
  will-change: transform;
}

.lyric-hero-artist {
  display: flex;
  align-items: center;
  color: rgb(var(--s-cover) / 0.6);
  position: relative;
}

/* 避免布局抖动：麦克风图标渐隐，文字向左平移，不改变真实容器布局 */
.lyric-hero-artist-icon {
  display: inline-flex;
  align-items: center;
  width: calc(var(--hero-base-font) * 1.2 + 6px);
  overflow: hidden;
  opacity: 1;
  transition: opacity var(--hero-transition-duration, 0.5s) cubic-bezier(0.25, 1, 0.5, 1);
}

.lyric-hero-artist-text {
  display: inline-block;
  transition: transform var(--hero-transition-duration, 0.5s) cubic-bezier(0.25, 1, 0.5, 1);
}

.lyric-hero-song-data.state-lyric .lyric-hero-artist-icon,
.lyric-hero-song-data.lyric .lyric-hero-artist-icon {
  opacity: 0;
}

.lyric-hero-song-data.state-lyric .lyric-hero-artist-text,
.lyric-hero-song-data.lyric .lyric-hero-artist-text {
  transform: translateX(calc(-1 * (var(--hero-base-font) * 1.2 + 6px)));
}

/* 字体样式统一固定为信息页的较大字号，靠父级 transform 缩放即可 */
.lyric-hero-title {
  font-size: calc(var(--hero-base-font) * 2);
  line-height: 1.25;
  font-weight: 600;
  max-width: 92vw;
}

.lyric-hero-artist {
  font-size: calc(var(--hero-base-font) * 1.2);
}

.lyric-body {
  position: relative;
  min-height: 0;
  flex: 1;
  margin-inline: 8px;
  --lp-padding-x: 0.34em;
  --lp-line-padding: 0.4em 0.34em;
  /* Android WebView 对中文字体默认不做 weight 合成（只挑最接近的可用 weight），
     导致 700 / 900 在很多设备上视觉无差异，平板 700 看着粗、手机 700 看着不够粗。
     显式启用 weight & style 合成，让中间档（500/600/800）真正生效。 */
  font-synthesis: weight style;
  -webkit-font-synthesis: weight style;
  opacity: 0;
  transform: none;
  transition: opacity 0.22s ease;
  will-change: opacity;
  mask-image: linear-gradient(
    180deg,
    transparent 0%,
    rgb(0 0 0) 10%,
    rgb(0 0 0) 90%,
    transparent 100%
  );
}

.lyric-sheet-open .lyric-body {
  transform: none;
  opacity: 1;
}

.lyric-floating-controls {
  position: absolute;
  right: 0;
  bottom: 0;
  left: 0;
  z-index: 18;
  display: flex;
  flex-direction: column;
  align-items: stretch;
  gap: 16px;
  height: calc(
    clamp(260px, 30vh, 320px) +
      var(--mobile-safe-bottom, var(--android-fullscreen-safe-bottom, 0px))
  );
  padding: 64px 36px
    calc(20px + var(--mobile-safe-bottom, var(--android-fullscreen-safe-bottom, 0px)));
  justify-content: flex-end;
  color: rgb(var(--s-cover));
  pointer-events: none;
  touch-action: manipulation;
  isolation: isolate;
}

.lyric-floating-controls::before,
.lyric-floating-controls::after {
  position: absolute;
  z-index: 0;
  content: "";
  pointer-events: none;
}

.lyric-floating-controls::before {
  inset: 0;
  background: linear-gradient(180deg, transparent 0%, rgb(var(--s-cover) / 0.06) 100%);
  opacity: 0.45;
}

.lyric-floating-controls::after {
  right: 0;
  bottom: 0;
  left: 0;
  height: 112px;
  background: none;
  opacity: 0;
}

.lyric-floating-controls > * {
  position: relative;
  z-index: 1;
  opacity: 1;
  filter: none;
  pointer-events: auto;
}

.lyric-controls-wake-shield {
  position: absolute;
  right: 0;
  bottom: 0;
  left: 0;
  z-index: 17;
  height: calc(
    clamp(112px, 16vh, 152px) +
      var(--mobile-safe-bottom, var(--android-fullscreen-safe-bottom, 0px))
  );
  pointer-events: auto;
  touch-action: manipulation;
}

.lyric-floating-actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 4px;
  width: 100%;
  pointer-events: none;
}

.lyric-floating-actions > * {
  pointer-events: auto;
}

.lyric-floating-controls.is-wake-blocking > * {
  pointer-events: none;
}

.lyric-floating-controls.is-transition-locking > * {
  pointer-events: none;
}

.lyric-controls-enter-active {
  transition: opacity 430ms cubic-bezier(0.16, 1, 0.3, 1);
}

.lyric-controls-leave-active {
  transition: opacity 280ms cubic-bezier(0.4, 0, 1, 1);
}

.lyric-controls-enter-active::before,
.lyric-controls-enter-active::after {
  transition: opacity 520ms cubic-bezier(0.16, 1, 0.3, 1);
}

.lyric-controls-leave-active::before,
.lyric-controls-leave-active::after {
  transition: opacity 320ms cubic-bezier(0.4, 0, 1, 1);
}

.lyric-controls-enter-active .lyric-floating-progress {
  transition:
    opacity 320ms cubic-bezier(0.16, 1, 0.3, 1) 60ms,
    transform 320ms cubic-bezier(0.16, 1, 0.3, 1) 60ms;
}

.lyric-controls-enter-active .lyric-floating-buttons .s-button {
  transition:
    opacity 380ms cubic-bezier(0.16, 1, 0.3, 1),
    transform 380ms cubic-bezier(0.16, 1, 0.3, 1);
}

.lyric-controls-enter-active .lyric-floating-buttons .s-button:nth-child(1) {
  transition-delay: 120ms;
}

.lyric-controls-enter-active .lyric-floating-buttons .s-button:nth-child(2) {
  transition-delay: 180ms;
}

.lyric-controls-enter-active .lyric-floating-buttons .s-button:nth-child(3) {
  transition-delay: 240ms;
}

.lyric-controls-leave-active .lyric-floating-progress {
  transition:
    opacity 180ms cubic-bezier(0.4, 0, 1, 1),
    transform 180ms cubic-bezier(0.4, 0, 1, 1);
}

.lyric-controls-leave-active .lyric-floating-buttons .s-button {
  transition:
    opacity 160ms cubic-bezier(0.4, 0, 1, 1),
    transform 160ms cubic-bezier(0.4, 0, 1, 1);
}

.lyric-controls-enter-active,
.lyric-controls-leave-active,
.lyric-controls-enter-active::before,
.lyric-controls-leave-active::before,
.lyric-controls-enter-active::after,
.lyric-controls-leave-active::after,
.lyric-controls-enter-active .lyric-floating-progress,
.lyric-controls-leave-active .lyric-floating-progress,
.lyric-controls-enter-active .lyric-floating-buttons .s-button,
.lyric-controls-leave-active .lyric-floating-buttons .s-button {
  will-change: opacity, transform;
}

.lyric-controls-enter-from,
.lyric-controls-leave-to {
  opacity: 0;
}

.lyric-controls-enter-from::before,
.lyric-controls-leave-to::before,
.lyric-controls-enter-from::after,
.lyric-controls-leave-to::after {
  opacity: 0;
}

.lyric-controls-enter-from .lyric-floating-progress,
.lyric-controls-leave-to .lyric-floating-progress {
  opacity: 0;
  transform: translate3d(0, 10px, 0);
}

.lyric-controls-enter-from .lyric-floating-buttons .s-button,
.lyric-controls-leave-to .lyric-floating-buttons .s-button {
  opacity: 0;
  transform: translate3d(0, 14px, 0) scale(0.9);
}

/* 退出歌词页时如果底栏从隐藏变为显示，禁用位移滑入动画，仅保留透明度淡入，消除突兀的“顿挫感” */
.full-player-mobile[data-hero-close="true"] .lyric-controls-enter-active,
.full-player-mobile[data-hero-close="true"] .lyric-controls-enter-active::before,
.full-player-mobile[data-hero-close="true"] .lyric-controls-enter-active::after,
.full-player-mobile[data-hero-close="true"] .lyric-controls-enter-active .lyric-floating-progress,
.full-player-mobile[data-hero-close="true"]
  .lyric-controls-enter-active
  .lyric-floating-buttons
  .s-button {
  transition: opacity 320ms ease !important;
  transform: none !important;
}

.full-player-mobile[data-hero-close="true"] .lyric-controls-enter-from .lyric-floating-progress,
.full-player-mobile[data-hero-close="true"]
  .lyric-controls-enter-from
  .lyric-floating-buttons
  .s-button {
  transform: none !important;
}

.lyric-floating-progress {
  display: flex;
  flex-direction: column;
  gap: 8px;
  pointer-events: auto;
  touch-action: pan-x;
}

.lyric-floating-time-row {
  display: grid;
  /* 只留左右两列：中间那列原本给已移除的竖屏音质标签，留着会把倒计时挤到中间 */
  grid-template-columns: 1fr 1fr;
  align-items: center;
  gap: 12px;
  color: rgb(var(--s-cover) / 0.58);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}

.lyric-floating-time-row > span:last-child {
  text-align: right;
}

/* 控制行：♥ / 上一首 / 播放 / 下一首 / 队列 同一行，space-evenly 保证相邻间隔一致；
   负边距抵消容器 36px 内边距，让 320px 宽的机型也能一行放下五个控件 */
.lyric-control-row {
  display: flex;
  align-items: center;
  justify-content: space-evenly;
  gap: 0;
  margin: 0 -16px;
  min-height: 70px;
  pointer-events: auto;
  touch-action: manipulation;
}

/* 窄屏再往外吃一点内边距，保证 320~380px 机型的五个控件不至于挤在一起 */
@media (max-width: 380px) {
  .lyric-control-row {
    margin: 0 -26px;
  }
}

.mobile-queue-trigger {
  position: relative;
  flex-shrink: 0;
  z-index: 2;
  width: 44px;
  height: 44px;
  padding: 0;
  border: none;
  border-radius: 999px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  color: rgb(var(--s-cover));
  background: transparent;
  opacity: 0.88;
  transition:
    opacity 180ms ease,
    background-color 180ms ease;
}

.mobile-queue-trigger.open,
.mobile-queue-trigger:active {
  background: rgb(var(--s-cover) / 0.1);
  opacity: 1;
}

.mobile-queue-panel {
  position: absolute;
  inset: calc(56px + var(--mobile-safe-top, var(--safe-area-top, 0px))) 28px
    calc(104px + var(--mobile-safe-bottom, var(--android-fullscreen-safe-bottom, 0px)));
  z-index: 32;
  overflow: hidden;
  color: rgb(var(--s-cover));
  pointer-events: auto;
  border: 1px solid rgb(var(--s-cover) / 0.1);
  border-radius: 30px;
  background:
    linear-gradient(180deg, rgb(var(--s-cover) / 0.08), transparent 34%),
    rgb(var(--s-surface) / 0.48);
  box-shadow:
    0 22px 60px rgb(0 0 0 / 0.22),
    inset 0 1px 0 rgb(var(--s-cover) / 0.08);
  backdrop-filter: blur(30px) saturate(1.25);
}

.mobile-queue-panel :deep(.queue-panel) {
  padding: 12px 6px 8px;
}

.mobile-queue-panel :deep(.queue-panel-header) {
  align-items: center;
  gap: 10px;
  padding: 0 6px 10px 10px;
}

.mobile-queue-panel :deep(.queue-panel-heading) {
  font-size: 22px;
  line-height: 1.05;
  margin: 0;
}

.mobile-queue-panel :deep(.queue-panel-actions) {
  gap: 8px;
}

.mobile-queue-panel :deep(.queue-panel-header .s-button) {
  width: 38px;
  height: 38px;
}

.mobile-queue-panel :deep(.sv-virtual-list) {
  margin-inline: 0;
  padding-inline: 6px;
}

.mobile-queue-panel :deep(.queue-panel-item-shell) {
  padding: 4px 6px;
}

.mobile-queue-panel :deep(.s-button) {
  z-index: 8;
  pointer-events: auto;
}

.lyric-floating-buttons .s-button {
  position: relative;
  isolation: isolate;
  overflow: hidden;
  background-color: transparent;
  box-shadow: none;
  transform: scale(1);
}

.lyric-floating-buttons .s-button > * {
  position: relative;
  z-index: 1;
}

.lyric-floating-buttons .s-button::before {
  position: absolute;
  inset: 0;
  z-index: 0;
  content: "";
  border-radius: inherit;
  background:
    radial-gradient(circle at 50% 35%, rgb(var(--s-cover) / 0.16), transparent 68%),
    rgb(var(--s-cover) / 0.08);
  box-shadow:
    0 10px 26px rgb(0 0 0 / 0.14),
    inset 0 1px 0 rgb(var(--s-cover) / 0.12);
  opacity: 0;
  transition:
    opacity 200ms ease,
    background-color 200ms ease;
}

.lyric-floating-buttons .s-button:nth-child(2) {
  background-color: transparent;
}

.lyric-floating-buttons .s-button:nth-child(2)::before {
  background:
    radial-gradient(circle at 50% 35%, rgb(var(--s-cover) / 0.22), transparent 70%),
    rgb(var(--s-cover) / 0.12);
  box-shadow:
    0 12px 34px rgb(0 0 0 / 0.18),
    0 0 28px rgb(var(--s-cover) / 0.12),
    inset 0 1px 0 rgb(var(--s-cover) / 0.16);
}

.lyric-floating-buttons .s-button:active::before {
  opacity: 1;
  background:
    radial-gradient(circle at 50% 35%, rgb(var(--s-cover) / 0.24), transparent 68%),
    rgb(var(--s-cover) / 0.16);
}

.lyric-entry-wrap {
  position: absolute;
  right: 0;
  bottom: 0;
  left: 0;
  z-index: 15;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: flex-end;
  gap: 10px;
  height: calc(
    clamp(200px, 22vh, 230px) +
      var(--mobile-safe-bottom, var(--android-fullscreen-safe-bottom, 0px))
  );
  padding-bottom: calc(
    24px + var(--mobile-safe-bottom, var(--android-fullscreen-safe-bottom, 0px))
  );
  pointer-events: auto;
  touch-action: manipulation;
}

.pad-portrait .cover-region {
  margin-top: calc(72px + var(--mobile-safe-top, var(--safe-area-top, 0px)));
  margin-bottom: 24px;
  min-height: clamp(300px, calc(var(--page-zoom-100vh, 100vh) * 0.44), 520px);
}

.pad-portrait .cover-shell {
  width: clamp(320px, 72vw, 520px);
}

.pad-portrait .info-page {
  padding-right: clamp(32px, 6vw, 56px);
  padding-left: clamp(32px, 6vw, 56px);
  padding-bottom: calc(
    32px + var(--mobile-safe-bottom, var(--android-fullscreen-safe-bottom, 0px))
  );
}

.pad-portrait .lyric-page {
  padding-top: calc(72px + var(--mobile-safe-top, var(--safe-area-top, 0px)));
  padding-bottom: calc(
    32px + var(--mobile-safe-bottom, var(--android-fullscreen-safe-bottom, 0px))
  );
}

.pad-portrait .lyric-body {
  margin-inline: var(--landscape-lyric-padding-x, 0px);
}

.pad-portrait .mobile-top-bar {
  height: calc(72px + var(--mobile-safe-top, var(--safe-area-top, 0px)));
  padding: var(--mobile-safe-top, var(--safe-area-top, 0px)) 32px 0;
}

/* ── 手机横屏：左右分栏布局 ── */
/* 顶栏对齐参考项目 PlayerMenu landscape：min-height 56px + padding 0 12px */
.phone-landscape .mobile-top-bar {
  height: calc(56px + var(--mobile-safe-top, var(--safe-area-top, 0px)));
  padding: var(--mobile-safe-top, var(--safe-area-top, 0px)) 20px 0;
  justify-content: space-between;
}

/* 内容区不画背景，由父级 PlayerBackground 提供（对齐参考项目 FullPlayerMobileLandscape 透明） */
.phone-landscape {
  color: rgb(var(--s-cover));
}

.landscape-layout {
  position: absolute;
  z-index: 1;
  top: calc(56px + var(--mobile-safe-top, var(--safe-area-top, 0px)));
  left: 0;
  right: 0;
  /* grid 只负责静态分栏；切歌词时列宽瞬切、位移用 transform 补间（合成器动画，不逐帧重排） */
  display: grid;
  grid-template-columns: 38fr 62fr;
  width: auto;
  height: calc(
    100% - 56px - var(--mobile-safe-top, var(--safe-area-top, 0px)) - 45px -
      var(--mobile-safe-bottom, var(--android-fullscreen-safe-bottom, 0px))
  );
  align-items: center;
}

.landscape-left {
  position: relative;
  width: 100%;
  height: 100%;
  min-width: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 8px 16px 6px;
  gap: 12px;
  transform: translateX(var(--landscape-cover-offset-x, 52px));
  transition: opacity 260ms ease;
}

.landscape-cover {
  width: 70%;
  max-width: 220px;
  aspect-ratio: 1 / 1;
  height: auto;
  flex-shrink: 0;
  border-radius: 16px;
  overflow: hidden;
  box-shadow: 0 12px 28px rgba(0, 0, 0, 0.28);
  background-color: rgba(255, 255, 255, 0.06);
}

/* 重置 PlayerCover 内部圆角与阴影，由外层 .landscape-cover 统一提供 */
.landscape-cover :deep(> div) {
  border-radius: 0 !important;
  box-shadow: none !important;
}

.landscape-info {
  width: 100%;
  max-width: 260px;
  text-align: center;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 3px;
  transition: opacity 180ms ease;
}

/* 切换帧整块藏起来，避开「文字宽度变化」那一帧的硬跳，之后再淡入 */
.landscape-info.is-hidden {
  opacity: 0;
  transition: none;
}

.landscape-name {
  font-size: 18px;
  font-weight: 600;
  line-height: 1.25;
  max-width: 100%;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.landscape-meta {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 3px;
  width: 100%;
  min-width: 0;
}

/* 分隔符只在「无歌词/隐藏歌词」的同行排版下出现 */
.landscape-meta-sep {
  display: none;
  flex-shrink: 0;
  opacity: 0.5;
}

.landscape-ar-line,
.landscape-album-line {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 14px;
  opacity: 0.75;
  min-width: 0;
  max-width: 100%;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

/* 无歌词/隐藏歌词：封面居中且纵向更宽裕，歌名独占一行，歌手/专辑合并成一行并各自截断，互不重叠 */
.landscape-layout.no-lyric .landscape-info {
  /* 居中态左栏是整幅宽度的 grid 单元格，用视口宽度取信息块宽度，
     让歌名尽量完整显示，只有真的超长才折行省略 */
  width: min(92vw, 720px);
  max-width: none;
}

.landscape-layout.no-lyric .landscape-meta {
  flex-direction: row;
  align-items: center;
  justify-content: center;
  gap: 6px;
}

.landscape-layout.no-lyric .landscape-meta-sep {
  display: inline;
}

.landscape-layout.no-lyric .landscape-ar-line,
.landscape-layout.no-lyric .landscape-album-line {
  max-width: calc(50% - 10px);
}

.landscape-ar-line .ar,
.landscape-album-line .album {
  overflow: hidden;
  text-overflow: ellipsis;
}

.landscape-album-line {
  font-size: 13px;
  opacity: 0.6;
}

/* 歌词列收起时（无歌词 / 手动隐藏）：左栏不再固定 38%，取消用户设定的横向偏移，
   封面与歌曲信息在整幅宽度内居中，正好与底部居中的播放按钮同轴 */
.landscape-layout.no-lyric {
  grid-template-columns: 1fr;
}

.landscape-layout.no-lyric .landscape-left {
  width: 100%;
  /* 居中态不带用户设定的横向偏移 */
  transform: none;
}

/* 居中态没有歌词列分担宽度，左栏是 shrink-to-fit：封面若继续按百分比取值会被压得很小，
   改成按可用高度取尺寸，让居中后的封面撑满纵向空间 */
.landscape-layout.no-lyric .landscape-cover {
  width: clamp(180px, 50vh, 340px);
  max-width: none;
}

/* 补间期间抬高层级：封面从歌词列上方掠过，不被歌词文字压住 */
.landscape-layout.is-flipping .landscape-left {
  z-index: 2;
}

.landscape-layout.no-lyric .landscape-right {
  /* 脱离文档流：宽度不参与布局，只做淡出，切歌时不会逐帧重排整页 */
  position: absolute;
  top: 0;
  right: 0;
  bottom: 0;
  width: 62%;
  opacity: 0;
  pointer-events: none;
}

.landscape-right {
  position: relative;
  transition: opacity 300ms ease;
  height: 100%;
  min-width: 0;
  display: flex;
  flex-direction: column;
  justify-content: center;
  overflow: hidden;
  mix-blend-mode: var(--lyric-blend-mode, normal);
}

.landscape-right.is-queue-open .landscape-lyric-body {
  opacity: 0;
  pointer-events: none;
}

/* 正值收紧歌词内容，负值通过外边距向两侧扩展。 */
.landscape-right :deep(.am-lyric),
.landscape-right :deep(.amll-lyric-player),
.landscape-right :deep(.default-lyric),
.landscape-right :deep(.lyric-scroll-container) {
  box-sizing: border-box !important;
  padding-left: max(0px, var(--landscape-lyric-padding-x, 0px)) !important;
  padding-right: max(0px, var(--landscape-lyric-padding-x, 0px)) !important;
  margin-left: min(0px, var(--landscape-lyric-padding-x, 0px)) !important;
  margin-right: min(0px, var(--landscape-lyric-padding-x, 0px)) !important;
}

/* 横屏歌词顶部占位压缩为 80px，避免首行被顶栏遮挡 */
.landscape-right :deep(.lyric-scroll-container) .placeholder:first-child {
  height: 80px !important;
}

/* 横屏隐藏歌词浮动菜单 */
.landscape-right :deep(.lyric-menu) {
  display: none !important;
}

.landscape-lyric-body {
  position: relative;
  min-height: 0;
  flex: 1;
  opacity: 1;
  transition: opacity 240ms ease;
  --lp-padding-x: 0.42em;
  --lp-line-padding: 0.45em 0.42em;
  font-synthesis: weight style;
  -webkit-font-synthesis: weight style;
  mask-image: linear-gradient(
    180deg,
    transparent 0%,
    rgb(0 0 0) 10%,
    rgb(0 0 0) 90%,
    transparent 100%
  );
}

/* 横屏底栏：对齐参考项目 PlayerControl landscape 三列 grid */
.landscape-controls {
  position: absolute;
  bottom: 0;
  left: 0;
  right: 0;
  height: calc(45px + var(--mobile-safe-bottom, var(--android-fullscreen-safe-bottom, 0px)));
  padding: 0 30px var(--mobile-safe-bottom, var(--android-fullscreen-safe-bottom, 0px));
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  align-items: center;
  gap: 0;
  z-index: 10;
}

.landscape-control-left,
.landscape-control-right {
  display: flex;
  align-items: center;
  gap: 10px;
  height: 100%;
  padding-top: 6px;
  min-width: 0;
}

.landscape-control-left {
  justify-content: flex-start;
}

.landscape-control-right {
  justify-content: flex-end;
}

.landscape-control-right .menu-icon.open {
  background-color: rgb(var(--s-cover) / 0.16);
  opacity: 1;
}

.landscape-control-center {
  max-height: 45px;
  height: 100%;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 0;
}

.landscape-progress {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  max-width: 480px;
  height: 18px;
  font-size: 12px;
}

.landscape-time-text {
  font-size: 12px;
  font-variant-numeric: tabular-nums;
  opacity: 0.78;
  white-space: nowrap;
}

.landscape-buttons {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 0;
  height: 38px;
}

/* menu-icon：40x40 方形圆角，对齐参考项目 PlayerMenu/PlayerControl 的 .menu-icon */
.menu-icon {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 40px;
  height: 40px;
  border-radius: 8px;
  transition:
    opacity 0.3s,
    background-color 0.3s,
    transform 0.3s;
  cursor: pointer;
  color: rgb(var(--s-cover));
  pointer-events: auto;
}

.menu-icon:hover {
  transform: scale(1.05);
  background-color: rgb(var(--s-cover) / 0.14);
}

.menu-icon:active {
  transform: scale(1);
}

.menu-icon.disabled {
  opacity: 0.4;
  pointer-events: none;
}

/* 顶栏左侧 menu-icon 默认半透明，open 状态全亮（对齐参考项目 PlayerMenu .left .menu-icon） */
.top-bar-left .menu-icon {
  opacity: 0.6;
}

.top-bar-left .menu-icon.open {
  opacity: 1;
}

.top-bar-left .menu-icon:hover {
  opacity: 1;
}

/* btn-icon：38x38 圆形，对齐参考项目 PlayerControl .btn-icon */
.btn-icon {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 38px;
  height: 38px;
  border-radius: 50%;
  margin: 0 4px;
  transition:
    background-color 0.3s,
    transform 0.3s;
  cursor: pointer;
  color: rgb(var(--s-cover));
}

.btn-icon:hover {
  transform: scale(1.1);
  background-color: rgb(var(--s-cover) / 0.14);
}

.btn-icon:active {
  transform: scale(1);
}

.btn-icon.disabled {
  opacity: 0.4;
  pointer-events: none;
}

/* play-pause：44x44 圆形 + cover 色背景，对齐参考项目 n-button.play-pause */
.btn-icon.play-pause {
  width: 44px;
  height: 44px;
  margin: 0 12px;
  background-color: rgb(var(--s-cover) / 0.14);
}

.btn-icon.play-pause:hover {
  transform: scale(1.1);
  background-color: rgb(var(--s-cover) / 0.2);
}

.btn-icon.play-pause.loading {
  opacity: 0.6;
  pointer-events: none;
}

.landscape-quality-pill {
  min-width: 42px;
  height: 28px;
  padding: 0 10px;
  border: 1px solid rgb(var(--s-cover) / 0.36);
  border-radius: 9px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 13px;
  font-weight: 600;
  color: rgb(var(--s-cover));
  background: rgb(var(--s-cover) / 0.08);
}

.landscape-volume-panel {
  width: 48px;
  padding: 12px 10px 10px;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  color: rgb(var(--s-cover));
}

.landscape-volume-slider {
  height: 120px;
}

.landscape-volume-value {
  border: 0;
  background: transparent;
  color: currentColor;
  font-size: 11px;
  font-variant-numeric: tabular-nums;
  opacity: 0.78;
  cursor: pointer;
}

.landscape-queue-trigger {
  position: relative;
}

.landscape-queue-badge {
  position: absolute;
  /* 贴到图标外角，避免盖住图标本体；尺寸按「三位数仍不压字形」收紧 */
  top: -4px;
  right: -5px;
  min-width: 17px;
  height: 17px;
  padding: 0 5px;
  border-radius: 999px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 11px;
  font-weight: 600;
  line-height: 1;
  color: rgb(var(--s-cover));
  background: rgb(var(--s-cover) / 0.26);
  backdrop-filter: blur(18px);
}

.landscape-queue-panel {
  position: absolute;
  inset: 0 max(20px, var(--landscape-lyric-padding-x, 0px));
  z-index: 4;
  overflow: hidden;
  color: rgb(var(--s-cover));
  pointer-events: auto;
}

/*
 * QueuePanel 内的 SButton 在 .landscape-right 这个 mix-blend-mode stacking context 内，
 * 理论上 z-4 已经足够在 .landscape-lyric-body 之上，但 Android WebView 上
 * 仍偶发收到 transparent 误判导致不响应 click。强制提升到 20 并明确 pointer-events。
 */
.landscape-queue-panel :deep(.s-button) {
  position: relative;
  z-index: 20;
  pointer-events: auto;
}

.landscape-queue-enter-active,
.landscape-queue-leave-active {
  transition:
    opacity 240ms ease,
    transform 240ms cubic-bezier(0.22, 1, 0.36, 1);
}

.landscape-queue-enter-from,
.landscape-queue-leave-to {
  opacity: 0;
  transform: translateX(18px) scale(0.98);
}

/* 顶栏左/右容器：恢复 pointer-events，避免被父级 pointer-events none 截断 */
.top-bar-left {
  display: flex;
  align-items: center;
  gap: 8px;
  pointer-events: auto;
}

.top-bar-right {
  display: flex;
  align-items: center;
  gap: 8px;
  pointer-events: auto;
}

/* 横屏底栏左列：让 QuickActionsMenu 的 trigger 对齐 menu-icon 40x40 方形圆角 */
.landscape-control-left :deep(.s-button) {
  width: 40px !important;
  height: 40px !important;
  border-radius: 8px !important;
}

/* QualityControl 沿用 .landscape-quality-pill 的视觉尺寸：28px 高度、圆角 9px */
.landscape-control-right :deep(.cursor-pointer) {
  min-width: 42px;
  height: 28px;
  padding: 0 10px;
  border-radius: 9px;
  font-size: 13px;
  font-weight: 600;
}

/* ── 横屏切换 Stagger 错开动画 ── */
@keyframes stagger-reveal-cover {
  from {
    opacity: 0;
    transform: scale(0.96);
  }
  to {
    opacity: 1;
    transform: scale(1);
  }
}

@keyframes stagger-reveal-title {
  from {
    opacity: 0;
    transform: translateY(8px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}

@keyframes stagger-reveal-lyric {
  from {
    opacity: 0;
    transform: translateX(20px);
  }
  to {
    opacity: 1;
    transform: translateX(0);
  }
}

@keyframes stagger-reveal-control {
  from {
    opacity: 0;
    transform: translateY(12px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}

@keyframes stagger-leave-cover {
  from {
    opacity: 1;
    transform: scale(1);
  }
  to {
    opacity: 0;
    transform: scale(0.96);
  }
}

@keyframes stagger-leave-title {
  from {
    opacity: 1;
    transform: translateY(0);
  }
  to {
    opacity: 0;
    transform: translateY(-8px);
  }
}

@keyframes stagger-leave-lyric {
  from {
    opacity: 1;
    transform: translateX(0);
  }
  to {
    opacity: 0;
    transform: translateX(-20px);
  }
}

@keyframes stagger-leave-control {
  from {
    opacity: 1;
    transform: translateY(0);
  }
  to {
    opacity: 0;
    transform: translateY(12px);
  }
}

/* 入场揭幕：cover 即刻，title 延迟 80ms，lyric 延迟 120ms，control 延迟 160ms */
[data-orientation-phase="enter-revealing"] [data-stagger="cover"] {
  animation: stagger-reveal-cover 200ms cubic-bezier(0.22, 1, 0.36, 1) 0ms forwards;
}
[data-orientation-phase="enter-revealing"] [data-stagger="title"] {
  animation: stagger-reveal-title 220ms cubic-bezier(0.22, 1, 0.36, 1) 80ms forwards;
}
[data-orientation-phase="enter-revealing"] [data-stagger="lyric"] {
  animation: stagger-reveal-lyric 260ms cubic-bezier(0.22, 1, 0.36, 1) 120ms forwards;
}
[data-orientation-phase="enter-revealing"] [data-stagger="control"] {
  animation: stagger-reveal-control 220ms cubic-bezier(0.22, 1, 0.36, 1) 160ms forwards;
}

/* 出场收起：cover 即刻，title 延迟 20ms，lyric 延迟 40ms，control 延迟 60ms */
[data-orientation-phase="exit-collapsing"] [data-stagger="cover"] {
  animation: stagger-leave-cover 180ms cubic-bezier(0.22, 1, 0.36, 1) 0ms forwards;
}
[data-orientation-phase="exit-collapsing"] [data-stagger="title"] {
  animation: stagger-leave-title 180ms cubic-bezier(0.22, 1, 0.36, 1) 20ms forwards;
}
[data-orientation-phase="exit-collapsing"] [data-stagger="lyric"] {
  animation: stagger-leave-lyric 200ms cubic-bezier(0.22, 1, 0.36, 1) 40ms forwards;
}
[data-orientation-phase="exit-collapsing"] [data-stagger="control"] {
  animation: stagger-leave-control 180ms cubic-bezier(0.22, 1, 0.36, 1) 60ms forwards;
}

@media (prefers-reduced-motion: reduce) {
  [data-orientation-phase] [data-stagger] {
    animation: none !important;
  }
}
</style>
