/*
 * Tuffcord Mobile App Navigation, Video-Call Fullscreen, Mobile Settings & Gesture Controller
 *  - Clean 3-pane state machine via html[data-tc-pane="channels" | "chat" | "members"]
 *  - Clean 2-pane Discord Settings via html[data-tc-settings-pane="menu" | "content"]
 *  - Mobile Video Call Fullscreen via html[data-tc-call-fs="true"] + .tc-call-fs-tile (blocks desktop minimize toggle!)
 *  - Triggers resize dispatch on pane changes so Discord virtualized chat scroller always renders immediately
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
(function () {
    function bootMobile() {
        const ROOT = document.documentElement;
        if (!ROOT) {
            setTimeout(bootMobile, 25);
            return;
        }
        if (window.__TUFFCORD_MOBILE_CONTROLLER_READY__) return;
        window.__TUFFCORD_MOBILE_CONTROLLER_READY__ = true;

        function initialPane() {
            const p = location.pathname || "";
            const parts = p.split("/").filter(Boolean);
            if (parts[0] === "channels" && parts.length >= 3) {
                return "chat";
            }
            return "channels";
        }

        function syncDockActiveState(pane) {
            const dock = document.getElementById("tc-mob-dock");
            if (!dock) return;
            dock.setAttribute("data-pane", pane);
        }

        function triggerLayoutRefresh() {
            try {
                window.dispatchEvent(new Event("resize"));
            } catch (_) {}
        }

        function setPane(next) {
            if (next !== "channels" && next !== "chat" && next !== "members") return;
            const root = document.documentElement;
            if (root) root.setAttribute("data-tc-pane", next);
            syncDockActiveState(next);
            setTimeout(triggerLayoutRefresh, 40);
            setTimeout(triggerLayoutRefresh, 240);
        }

        function getPane() {
            const root = document.documentElement;
            return (root && root.getAttribute("data-tc-pane")) || "channels";
        }

        setPane(initialPane());

        // --- Video Call Mobile Fullscreen State ---
        function exitCallFullscreen() {
            const root = document.documentElement;
            if (root) root.removeAttribute("data-tc-call-fs");
            document.querySelectorAll(".tc-call-fs-tile").forEach(el => {
                el.classList.remove("tc-call-fs-tile");
            });
            const bar = document.getElementById("tc-video-fs-bar");
            if (bar) bar.remove();
            setTimeout(triggerLayoutRefresh, 60);
        }

        function enterCallFullscreen(tile) {
            if (!tile) return;
            exitCallFullscreen();
            const root = document.documentElement;
            if (root) root.setAttribute("data-tc-call-fs", "true");
            tile.classList.add("tc-call-fs-tile");

            const bar = document.createElement("div");
            bar.id = "tc-video-fs-bar";
            bar.innerHTML = `
                <button type="button" id="tc-video-fs-exit">&#8595; Exit Fullscreen</button>
                <span class="tc-vfs-hint">Tap video to hide controls</span>
            `;
            bar.querySelector("#tc-video-fs-exit").onclick = (ev) => {
                ev.stopPropagation();
                exitCallFullscreen();
            };
            document.body.appendChild(bar);
            setTimeout(triggerLayoutRefresh, 60);
        }

        function toggleCallFullscreen(tile) {
            if (!tile) return;
            if (tile.classList.contains("tc-call-fs-tile")) {
                const bar = document.getElementById("tc-video-fs-bar");
                if (bar) {
                    bar.classList.toggle("tc-vfs-hidden");
                }
            } else {
                enterCallFullscreen(tile);
            }
        }

        // --- Mobile 2-Pane Settings State ---
        function setSettingsPane(next) {
            const root = document.documentElement;
            if (!root) return;
            if (next === "menu" || next === "content") {
                root.setAttribute("data-tc-settings-pane", next);
            } else {
                root.removeAttribute("data-tc-settings-pane");
            }
            const backBtn = document.getElementById("tc-mob-set-back");
            const titleEl = document.getElementById("tc-mob-set-title");
            if (backBtn) {
                backBtn.style.visibility = next === "content" ? "visible" : "hidden";
            }
            if (titleEl && next === "menu") {
                titleEl.textContent = "Settings";
            }
            setTimeout(triggerLayoutRefresh, 40);
        }

        function ensureMobileSettingsBar() {
            const view = document.querySelector('[class*="standardSidebarView_"]');
            const root = document.documentElement;
            if (!view) {
                if (root && root.hasAttribute("data-tc-settings-pane")) {
                    root.removeAttribute("data-tc-settings-pane");
                }
                const oldBar = document.getElementById("tc-mob-settings-bar");
                if (oldBar) oldBar.remove();
                return;
            }

            if (root && !root.getAttribute("data-tc-settings-pane")) {
                setSettingsPane("menu");
            }

            if (!document.getElementById("tc-mob-settings-bar")) {
                const bar = document.createElement("div");
                bar.id = "tc-mob-settings-bar";
                bar.innerHTML = `
                    <button type="button" id="tc-mob-set-back">&#8592; Settings</button>
                    <span id="tc-mob-set-title">Settings</span>
                    <button type="button" id="tc-mob-set-close">&#10005;</button>
                `;
                bar.querySelector("#tc-mob-set-back").onclick = (ev) => {
                    ev.stopPropagation();
                    setSettingsPane("menu");
                };
                bar.querySelector("#tc-mob-set-close").onclick = (ev) => {
                    ev.stopPropagation();
                    const closeBtn = view.querySelector('[class*="closeButton_"], [aria-label="Close"], [aria-label="Schließen"]');
                    if (closeBtn) closeBtn.click();
                    else {
                        document.dispatchEvent(new KeyboardEvent("keydown", { key: "Escape", keyCode: 27, bubbles: true }));
                    }
                };
                view.appendChild(bar);
                const cur = root ? root.getAttribute("data-tc-settings-pane") : "menu";
                setSettingsPane(cur || "menu");
            }
        }

        function isAnyModalOpen() {
            return Boolean(
                document.getElementById("tuffcord-quick-drawer")?.classList.contains("open") ||
                document.getElementById("tuffcord-settings-backdrop") ||
                document.getElementById("tuffcord-update-backdrop") ||
                document.querySelector('[role="dialog"], [class*="standardSidebarView_"], [class*="layer_"] [class*="focusLock_"]')
            );
        }

        // Native Android swipe handler called from MainActivity.kt GestureDetector
        window.__tuffcordMobileGesture = function (dir) {
            if (document.documentElement?.getAttribute("data-tc-call-fs") === "true") {
                return false;
            }
            const quickOpen = document.getElementById("tuffcord-quick-drawer")?.classList.contains("open");
            if (quickOpen) {
                if (dir === "up") {
                    document.getElementById("tc-qd-close")?.click();
                }
                return true;
            }
            const settingsPane = document.documentElement?.getAttribute("data-tc-settings-pane");
            if (settingsPane === "content" && dir === "right") {
                setSettingsPane("menu");
                return true;
            }
            if (isAnyModalOpen()) return false;

            const pane = getPane();
            if (dir === "right") {
                if (pane === "members") {
                    setPane("chat");
                    return true;
                }
                if (pane === "chat") {
                    setPane("channels");
                    return true;
                }
            } else if (dir === "left") {
                if (pane === "channels") {
                    setPane("chat");
                    return true;
                }
                if (pane === "chat") {
                    setPane("members");
                    return true;
                }
            }
            return false;
        };

        // Native Android Back button handler called from MainActivity.kt onBackPressed()
        window.__tuffcordMobileBack = function () {
            if (document.documentElement?.getAttribute("data-tc-call-fs") === "true") {
                exitCallFullscreen();
                return true;
            }
            const quick = document.getElementById("tuffcord-quick-drawer");
            if (quick && quick.classList.contains("open")) {
                document.getElementById("tc-qd-close")?.click();
                return true;
            }
            const updateModal = document.getElementById("tuffcord-update-backdrop");
            if (updateModal) {
                updateModal.remove();
                return true;
            }
            const settingsModal = document.getElementById("tuffcord-settings-backdrop");
            if (settingsModal) {
                settingsModal.remove();
                return true;
            }
            const settingsView = document.querySelector('[class*="standardSidebarView_"]');
            if (settingsView) {
                const sp = document.documentElement?.getAttribute("data-tc-settings-pane");
                if (sp === "content") {
                    setSettingsPane("menu");
                    return true;
                }
                const closeBtn = settingsView.querySelector('[class*="closeButton_"], [aria-label="Close"], [aria-label="Schließen"]');
                if (closeBtn) {
                    closeBtn.click();
                    return true;
                }
            }
            const closeModalBtn = document.querySelector(
                '[class*="closeButton_"], [aria-label="Close"], [aria-label="Schließen"]'
            );
            if (closeModalBtn && isAnyModalOpen()) {
                closeModalBtn.click();
                return true;
            }
            const pane = getPane();
            if (pane === "members") {
                setPane("chat");
                return true;
            }
            if (pane === "chat") {
                setPane("channels");
                return true;
            }
            return false;
        };

        // Intercept clicks cleanly for:
        // 1) Video Call camera/stream tiles -> open native Mobile Fullscreen instead of PC minimize toggle!
        // 2) Discord Settings category tabs -> slide cleanly from menu -> content
        // 3) DM / Server Channel taps -> slide cleanly to chat & trigger layout refresh
        function handleGlobalCaptureClick(ev) {
            const target = ev.target;
            if (!(target instanceof Element)) return;

            // 1) Ignore our own custom controls
            if (target.closest("#tc-video-fs-bar, #tc-mob-settings-bar, #tc-mob-dock, #tuffcord-pull-tab, #tuffcord-quick-drawer, #tuffcord-settings-backdrop")) {
                return;
            }

            // 2) Discord Settings sidebar category click -> switch to content view
            const settingsTab = target.closest('[class*="standardSidebarView_"] [class*="sidebarRegion_"] [role="tab"], [class*="standardSidebarView_"] [class*="sidebarRegion_"] [class*="item_"]');
            if (settingsTab) {
                const titleEl = document.getElementById("tc-mob-set-title");
                if (titleEl && settingsTab.textContent) {
                    titleEl.textContent = settingsTab.textContent.trim().slice(0, 28) || "Settings";
                }
                setTimeout(() => setSettingsPane("content"), 30);
                return;
            }

            // 3) Video Call / Stream tile tap -> open Mobile Fullscreen and block Discord's desktop minimize toggle!
            const fsBtn = target.closest(".tc-tile-fs-btn");
            if (fsBtn) {
                ev.preventDefault();
                ev.stopPropagation();
                const tile = fsBtn.closest('[class*="tile_"], [class*="participant_"], [class*="videoWrapper_"]') || fsBtn.parentElement;
                if (tile) enterCallFullscreen(tile);
                return;
            }

            const callTile = target.closest('[class*="callContainer_"] [class*="tile_"], [class*="videoGridWrapper_"] [class*="tile_"], [class*="root_"] [class*="tile_"], [class*="participant_"]');
            if (callTile) {
                const hasMedia = callTile.querySelector("video, canvas, [class*='video_'], [class*='streamPreview_']");
                // Allow clicks on actual action buttons (mute/stream menu/context menu) EXCEPT Discord's focus/minimize tile wrapper itself
                const isInteractiveControl = target.closest('button:not([class*="tile_"]):not([class*="videoWrapper_"]), a, [class*="contextMenu_"], [class*="moreButton_"], [class*="menu_"]');
                if (hasMedia && !isInteractiveControl) {
                    ev.preventDefault();
                    ev.stopPropagation();
                    if (typeof ev.stopImmediatePropagation === "function") ev.stopImmediatePropagation();
                    toggleCallFullscreen(callTile);
                    return;
                }
            }

            // 4) Sidebar Channel / DM tap -> open chat pane!
            const inSidebar = target.closest('[class*="sidebarList_"], nav[class*="privateChannels_"]');
            if (inSidebar) {
                if (target.closest('input, textarea, [class*="searchBar_"], [class*="closeButton_"], [class*="closeIcon_"], [aria-label*="Close DM"], [aria-label*="Create DM"], [aria-label*="Settings"], [aria-label*="Einstellungen"]')) {
                    return;
                }
                const isCategoryHeader = target.closest('[class*="containerDefault_"] [class*="mainContent_"]') && !target.closest('a[href]');
                const isChannelOrDm = target.closest(
                    'a[href*="/channels/"], [data-list-item-id*="channels"], [data-list-item-id*="private-channels"], [class*="channel_"], [class*="dm_"], [class*="link_"], [class*="interactive_"]'
                );
                if (isChannelOrDm && !isCategoryHeader) {
                    setTimeout(() => setPane("chat"), 40);
                    setTimeout(() => setPane("chat"), 220);
                    return;
                }
            }

            if (inSidebar && target.closest('[data-list-item-id*="friends"], a[href="/channels/@me"]')) {
                setTimeout(() => setPane("chat"), 60);
                return;
            }

            // Friends list row or profile "Message" button -> jump into chat
            if (target.closest('[class*="peopleListItem_"] [aria-label*="Message"], [class*="peopleListItem_"] [aria-label*="Nachricht"], [role="dialog"] button[class*="colorBrand_"], [class*="userProfileOuter_"] button')) {
                setTimeout(() => setPane("chat"), 120);
                setTimeout(() => setPane("chat"), 320);
            }
        }
        document.addEventListener("click", handleGlobalCaptureClick, true);

        // Watch URL transitions (/channels/...) so deep links & programmatic nav open chat & refresh layout
        let lastHref = location.href;
        function checkRouteChange() {
            if (location.href !== lastHref) {
                const prev = lastHref;
                lastHref = location.href;
                if (location.pathname.split("/").filter(Boolean).length >= 3 && prev !== lastHref) {
                    setPane("chat");
                }
            }
        }
        try {
            const origPush = history.pushState.bind(history);
            const origReplace = history.replaceState.bind(history);
            history.pushState = function () {
                const r = origPush.apply(history, arguments);
                setTimeout(checkRouteChange, 0);
                return r;
            };
            history.replaceState = function () {
                const r = origReplace.apply(history, arguments);
                setTimeout(checkRouteChange, 0);
                return r;
            };
        } catch (_) {}
        window.addEventListener("popstate", checkRouteChange);
        setInterval(checkRouteChange, 250);

        // Inject Fullscreen Expand (⤢) button onto active video/stream tiles
        function ensureVideoTileButtons() {
            const tiles = document.querySelectorAll('[class*="callContainer_"] [class*="tile_"], [class*="videoGridWrapper_"] [class*="tile_"]');
            tiles.forEach(tile => {
                if (!tile.querySelector("video, canvas")) return;
                if (!tile.querySelector(".tc-tile-fs-btn")) {
                    const btn = document.createElement("button");
                    btn.type = "button";
                    btn.className = "tc-tile-fs-btn";
                    btn.title = "Fullscreen";
                    btn.innerHTML = "&#x26F6;";
                    tile.appendChild(btn);
                }
            });
            // Clean up stale fullscreen state if the call ended
            if (document.documentElement?.getAttribute("data-tc-call-fs") === "true") {
                const activeTile = document.querySelector(".tc-call-fs-tile");
                if (!activeTile || !document.body.contains(activeTile)) {
                    exitCallFullscreen();
                }
            }
        }

        // Keep clean top-left Back button & top-right Members button in Discord's chat/friends header
        function ensureHeaderNavButtons() {
            const titleBars = document.querySelectorAll('[class*="page_"] section[class*="title_"], [class*="chat_"] > section[class*="title_"]');
            titleBars.forEach(bar => {
                if (!bar.querySelector("#tc-mob-back-btn")) {
                    const backBtn = document.createElement("button");
                    backBtn.id = "tc-mob-back-btn";
                    backBtn.type = "button";
                    backBtn.title = "Channels & DMs";
                    backBtn.innerHTML = "&#8592;";
                    backBtn.onclick = (e) => {
                        e.stopPropagation();
                        setPane(getPane() === "channels" ? "chat" : "channels");
                    };
                    bar.insertBefore(backBtn, bar.firstChild);
                }
                const toolbar = bar.querySelector('[class*="toolbar_"]');
                if (toolbar && !toolbar.querySelector("#tc-mob-members-btn")) {
                    const memBtn = document.createElement("button");
                    memBtn.id = "tc-mob-members-btn";
                    memBtn.type = "button";
                    memBtn.title = "Members";
                    memBtn.innerHTML = "&#128101;";
                    memBtn.onclick = (e) => {
                        e.stopPropagation();
                        setPane(getPane() === "members" ? "chat" : "members");
                    };
                    toolbar.appendChild(memBtn);
                }
            });
        }

        // Mount Discord Mobile style bottom tab dock (visible on Channels/DMs list, hidden inside Chat)
        function ensureMobileDock() {
            if (!document.body || document.getElementById("tc-mob-dock")) return;
            const dock = document.createElement("nav");
            dock.id = "tc-mob-dock";
            dock.setAttribute("data-pane", getPane());
            dock.innerHTML = `
                <button type="button" class="tc-dock-item" data-act="dms">
                    <span class="tc-dock-ico">&#128172;</span>
                    <span class="tc-dock-lbl">Messages</span>
                </button>
                <button type="button" class="tc-dock-item" data-act="chat">
                    <span class="tc-dock-ico">&#9993;</span>
                    <span class="tc-dock-lbl">Open Chat</span>
                </button>
                <button type="button" class="tc-dock-item" data-act="settings">
                    <span class="tc-dock-ico">&#9881;</span>
                    <span class="tc-dock-lbl">Settings</span>
                </button>
                <button type="button" class="tc-dock-item" data-act="tuffcord">
                    <span class="tc-dock-ico">&#10024;</span>
                    <span class="tc-dock-lbl">Tuffcord</span>
                </button>
            `;
            dock.querySelector('[data-act="dms"]').onclick = () => {
                const homeBtn = document.querySelector('[data-list-item-id="guildsnav___home"], a[href="/channels/@me"]');
                if (homeBtn) homeBtn.click();
                setPane("channels");
            };
            dock.querySelector('[data-act="chat"]').onclick = () => setPane("chat");
            dock.querySelector('[data-act="settings"]').onclick = () => {
                const gear = document.querySelector('button[aria-label="User Settings"], button[aria-label="Benutzereinstellungen"]');
                if (gear) gear.click();
            };
            dock.querySelector('[data-act="tuffcord"]').onclick = () => {
                window.__tuffcordOpenSettings && window.__tuffcordOpenSettings();
            };
            document.body.appendChild(dock);
        }

        setInterval(() => {
            ensureHeaderNavButtons();
            ensureMobileDock();
            ensureMobileSettingsBar();
            ensureVideoTileButtons();
        }, 350);
    }

    bootMobile();
})();
