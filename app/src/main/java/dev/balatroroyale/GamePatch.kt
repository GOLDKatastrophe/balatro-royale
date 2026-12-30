// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kyle J Gold and the Balatro Royale contributors

package dev.balatroroyale

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Small Android fixes applied to the player's own copy of the game when it is
 * installed. Nothing is distributed: the app adds one Lua file to the local
 * archive and has main.lua require it first.
 */
object GamePatch {
    /** Bump when PATCH_LUA changes; installed copies are re-patched on launch. */
    private const val PATCH_ID = "-- balatro-royale patch 25"
    private const val PATCH_FILE = "balatro_royale_patch.lua"

    /** Appended to main.lua: the patch's hook for wrapping game classes. */
    /** Names in copies patched before the app was renamed from Balatro Steam. */
    private const val LEGACY_PREFIX = "balatro_steam_"
    private const val PREFIX = "balatro_royale_"
    private const val AFTER_MAIN = "\nif balatro_royale_after_main then balatro_royale_after_main() end\n"

    private val PATCH_LUA = """
$PATCH_ID
-- Added by the Balatro Royale Android app.

-- Options from the launcher (written to the save folder before each start).
local royale = {}
do
  local ok, chunk = pcall(love.filesystem.load, 'royale_config.lua')
  if ok and chunk then
    local ok2, t = pcall(chunk)
    if ok2 and type(t) == 'table' then royale = t end
  end
end

-- Balatro's Graphics settings and the accessibility options from its Game tab,
-- changed from the launcher (at startup) or the second screen's Settings page
-- (while playing). Same effect as the game's own Options > Settings. Returns
-- true when something changed.
local function set_gfx(key, v)
  local g = G and G.SETTINGS and G.SETTINGS.GRAPHICS
  if not g then return false end
  if key == 'shadows' then
    v = (v == 'On' or v == true) and 'On' or 'Off'
    if g.shadows == v then return false end
    g.shadows = v
  elseif key == 'smoothing' then
    v = tonumber(v)
    if (v ~= 1 and v ~= 2) or g.texture_scaling == v then return false end
    g.texture_scaling = v
    -- At startup the game sets up its textures after this; while playing,
    -- reload them as the game's own option does.
    if G.ASSET_ATLAS and G.ASSET_ATLAS['cards_1'] and G.set_render_settings then G:set_render_settings() end
  elseif key == 'crt' then
    v = tonumber(v)
    if not v then return false end
    v = math.max(0, math.min(100, math.floor(v + 0.5)))
    if g.crt == v then return false end
    g.crt = v
  elseif key == 'bloom' then
    v = tonumber(v)
    if (v ~= 1 and v ~= 2) or g.bloom == v then return false end
    g.bloom = v
  elseif key == 'simple' then
    royale.simple_shader = (v == true or v == '1' or v == 'true')
    return true
  elseif key == 'contrast' then
    v = (v == true or v == '1' or v == 'true')
    if G.SETTINGS.colourblind_option == v then return false end
    G.SETTINGS.colourblind_option = v
    if G.FUNCS and G.FUNCS.refresh_contrast_mode and G.I and G.I.CARD then pcall(G.FUNCS.refresh_contrast_mode) end
  elseif key == 'motion' then
    v = (v == true or v == '1' or v == 'true')
    if (G.SETTINGS.reduced_motion and true or false) == v then return false end
    G.SETTINGS.reduced_motion = v
  elseif key == 'shake' then
    v = tonumber(v)
    if not v then return false end
    v = math.max(0, math.min(100, math.floor(v + 0.5)))
    if G.SETTINGS.screenshake == v then return false end
    G.SETTINGS.screenshake = v
  else
    return false
  end
  if G.save_settings then G:save_settings() end
  return true
end

local function gfx_state()
  local g = G and G.SETTINGS and G.SETTINGS.GRAPHICS
  if not g then return nil end
  local s = G.SETTINGS
  -- Screenshake starts as true, which the game reads as 50 (0 with reduced motion).
  local shake = type(s.screenshake) == 'number' and s.screenshake or (s.reduced_motion and 0 or 50)
  return { shadows = g.shadows == 'On', smoothing = g.texture_scaling == 2,
    crt = g.crt, bloom = g.bloom == 2, simple = royale.simple_shader and true or false,
    contrast = s.colourblind_option and true or false, motion = s.reduced_motion and true or false,
    shake = shake }
end

if love.system.getOS() == 'Android' then
  -- On Android, love.window.updateMode destroys and recreates the window and
  -- GL context, unloading and re-uploading every texture and shader: the game
  -- freezes. Window size, mode and display mean nothing on a phone-style
  -- screen (it is always the full surface), and "Windowed" would shrink the
  -- frame to 80% and leave an unpainted strip. So on Android:
  --   * vsync changes use love.window.setVSync, which rebuilds nothing;
  --   * the window is rebuilt only to become fullscreen without DPI scaling
  --     (once, at startup), always at the full surface size;
  --   * every other change is ignored.
  --
  -- DPI scaling off: Balatro sizes its canvas in window units. With Android's
  -- fractional density (2.30625 on the AYN Thor) 1920x1080 px is 832.5x468.3
  -- units, the canvas comes out 1918x1079 px, and the uncovered edge pixels
  -- show stale frames because the backbuffer is never cleared. In pixel units
  -- the canvas matches the screen exactly; Balatro scales its own layout.
  local updateMode = love.window.updateMode
  love.window.updateMode = function(_, _, flags)
    flags = flags or {}
    local _, _, current = love.window.getMode()
    if not current.fullscreen or current.usedpiscale then
      return updateMode(0, 0, {
        fullscreen = true, fullscreentype = 'desktop',
        vsync = flags.vsync, resizable = true, usedpiscale = false,
      })
    end
    if flags.vsync ~= nil and flags.vsync ~= current.vsync then
      love.window.setVSync(flags.vsync)
    end
    return true
  end

  -- Messages from the app (cloud sync results) arrive over UDP on loopback;
  -- the app finds the port in the save folder.
  local udp
  do
    local ok, socket = pcall(require, 'socket')
    if ok and socket then
      udp = socket.udp()
      if udp and udp:setsockname('127.0.0.1', 0) then
        udp:settimeout(0)
        local _, port = udp:getsockname()
        love.filesystem.write('royale_port', tostring(port))
      else
        udp = nil
      end
    end
  end

  -- A small note at the top of the screen, drawn after the CRT pass so it
  -- stays crisp.
  local toast = { text = royale.startup_message, t = nil }
  -- Back to the launcher. Balatro batches saves (every 30 s on desktop
  -- builds): flush what is pending, give the save thread a moment, then quit;
  -- the app brings the launcher up as the game closes.
  local quit_at
  function balatro_royale_quit()
    if G.FILE_HANDLER then G.FILE_HANDLER.force = true end
    quit_at = quit_at or love.timer.getTime() + 0.5
  end

  local function poll()
    if quit_at and love.timer.getTime() >= quit_at then
      quit_at = nil
      if G.FUNCS.quit then G.FUNCS.quit() else love.event.quit() end
    end
    if not udp then return end
    for _ = 1, 8 do
      local msg = udp:receive()
      if not msg then break end
      local kind, text = msg:match('^([^|]*)|(.*)$')
      if kind == 'toast' and text and #text > 0 then toast.text, toast.t = text, nil
      elseif kind == 'pause' then
        -- The companion screen's Pause button: open the pause menu, or close
        -- whatever menu is open.
        if G.OVERLAY_MENU then
          if G.FUNCS.exit_overlay_menu then G.FUNCS.exit_overlay_menu() end
        elseif G.STAGE == G.STAGES.RUN and G.FUNCS.options then
          G.FUNCS.options()
        end
      elseif kind == 'quit' then
        balatro_royale_quit()
      elseif kind == 'speed' then
        local v = tonumber(text)
        if v and v > 0 and v <= 16 then
          G.SETTINGS.GAMESPEED = v
          if G.save_settings then G:save_settings() end
          if G.FILE_HANDLER then G.FILE_HANDLER.force = true end
          toast.text, toast.t = 'Game speed ' .. text .. 'x', nil
        end
      elseif kind == 'gfx' and text then
        -- "crt=50", "shadows=On", "smoothing=2", "bloom=1", "simple=1"
        local key, v = text:match('^(%w+)=(.*)$')
        if key and set_gfx(key, v) and G.FILE_HANDLER then G.FILE_HANDLER.force = true end
      end
    end
  end

  -- Run info for the companion panel on a second screen (AYN Thor and other
  -- dual-screen devices). The app shows the panel and writes its UDP port to
  -- the save folder; twice a second the game sends a JSON snapshot of the run
  -- when it changed (and every few seconds anyway, in case one was lost).
  local companion = { port = nil, look = -1e9, check = -1e9, last = '', sent = -1e9 }

  local function jstr(v)
    return '"' .. (tostring(v):gsub('[%c"\\\\]', function(c) return string.format('\\u%04x', c:byte()) end)) .. '"'
  end
  local function enc(v)
    local t = type(v)
    if t == 'table' then
      local out = {}
      if v[1] ~= nil or next(v) == nil then
        for i = 1, #v do out[i] = enc(v[i]) end
        return '[' .. table.concat(out, ',') .. ']'
      end
      for k, x in pairs(v) do out[#out + 1] = jstr(k) .. ':' .. enc(x) end
      return '{' .. table.concat(out, ',') .. '}'
    elseif t == 'number' then
      if v ~= v or v == math.huge or v == -math.huge then return jstr(v) end
      if v == math.floor(v) and math.abs(v) < 1e15 then return string.format('%d', v) end
      return string.format('%.6g', v)
    elseif t == 'boolean' then
      return tostring(v)
    elseif v == nil then
      return 'null'
    end
    return jstr(v)
  end
  local function hex(c)
    if type(c) ~= 'table' or not c[1] then return nil end
    local function b(x) return math.max(0, math.min(255, math.floor((x or 0) * 255 + 0.5))) end
    return string.format('#%02x%02x%02x', b(c[1]), b(c[2]), b(c[3]))
  end
  -- As the game's own tooltips print them (plain concatenation).
  local function fmt(v)
    if v == nil then return '' end
    return tostring(v)
  end

  -- A card's description as lines of [text, colour, background] segments,
  -- with the same numbers the in-game tooltip shows. The game's own tooltip
  -- code works those out (jokers in the card's ability table, consumables
  -- inside generate_card_ui), so it runs as usual while localize keeps the
  -- numbers it is given for this card's description. Calls that would build
  -- tooltip nodes (and with them live text objects) are skipped; plain
  -- lookups such as an enhancement's name still go through.
  local function describe(card)
    local center = card.config and card.config.center
    if not center then return nil end
    local vars, got
    if center.name ~= 'Misprint' then -- Misprint's table makes live text objects
      local real = localize
      localize = function(args, misc)
        if type(args) == 'table' and (args.nodes ~= nil or args.type == 'name') then
          if not got and args.type == 'descriptions' and args.key == center.key then
            vars, got = args.vars, true
          end
          return {}
        end
        return real(args, misc)
      end
      -- Fallback: the numbers the card's ability table hands the tooltip
      -- (what a debuffed joker's description needs, since the game then
      -- shows a "debuffed" note instead).
      local real_ui, given = generate_card_ui, nil
      generate_card_ui = function(c, full, specific_vars, ...)
        if c == center and given == nil then given = specific_vars or false end
        return real_ui(c, full, specific_vars, ...)
      end
      pcall(card.generate_UIBox_ability_table, card)
      generate_card_ui, localize = real_ui, real
      if not got and given then vars = given end
    end
    if center.name == 'Misprint' then
      -- In game this one is animated text rather than a description.
      local e = card.ability and card.ability.extra or {}
      return { { { '+' .. fmt(e.min or 0) .. '-' .. fmt(e.max or 23), hex(G.C.MULT) or false, false },
                 { ' Mult', false, false } } }
    end
    local d = G.localization.descriptions[center.set]
    local loc = d and d[center.key]
    if not loc or not loc.text_parsed then return nil end
    -- Planets: if the tooltip's own numbers didn't come through, work them
    -- out the way the game does (level, hand name, mult and chips gained).
    local ht = center.set == 'Planet' and center.config and center.config.hand_type
    if ht and (not vars or vars[2] == nil) and G.GAME.hands[ht] then
      local h = G.GAME.hands[ht]
      local okn, hname = pcall(localize, ht, 'poker_hands')
      vars = { h.level, okn and hname or ht, h.l_mult, h.l_chips,
        colours = { h.level == 1 and G.C.UI.TEXT_DARK or G.C.HAND_LEVELS[math.min(7, h.level)] } }
    end
    vars = vars or {}
    local lines = {}
    for _, line in ipairs(loc.text_parsed) do
      local segs = {}
      for _, part in ipairs(line) do
        local s = {}
        for _, sub in ipairs(part.strings) do
          if type(sub) == 'string' then s[#s + 1] = sub else s[#s + 1] = fmt(vars[tonumber(sub[1])]) end
        end
        local c = part.control or {}
        local col = (c.V and vars.colours and vars.colours[tonumber(c.V)]) or (c.C and loc_colour(c.C))
        segs[#segs + 1] = { table.concat(s), hex(col) or false, c.X and hex(loc_colour(c.X)) or false }
      end
      lines[#lines + 1] = segs
    end
    return lines
  end

  local function cards(area)
    local out = {}
    for _, card in ipairs(area and area.cards or {}) do
      local center = card.config and card.config.center
      if center then
        local hidden = card.facing == 'back'
        local ok, name = pcall(localize, { type = 'name_text', key = center.key, set = center.set })
        local ok2, desc = false, nil
        if not hidden then ok2, desc = pcall(describe, card) end
        out[#out + 1] = {
          name = hidden and '???' or (ok and name) or center.name,
          set = center.set,
          edition = card.edition and card.edition.type or false,
          debuffed = card.debuff and true or false,
          sell = card.sell_cost,
          desc = ok2 and desc or false,
        }
      end
    end
    return out
  end

  local function snapshot()
    local g = G.GAME
    local snap = { speed = G.SETTINGS and G.SETTINGS.GAMESPEED or 1,
      crt = G.SETTINGS and G.SETTINGS.GRAPHICS and G.SETTINGS.GRAPHICS.crt, gfx = gfx_state() }
    if G.STAGE ~= G.STAGES.RUN or not g or not g.round_resets then
      snap.stage = 'menu'
      return snap
    end
    snap.stage = 'run'
    for k, v in pairs(G.STATES or {}) do if v == G.STATE then snap.state = k end end
    snap.paused = G.SETTINGS.paused and true or false
    snap.ante, snap.win_ante, snap.round = g.round_resets.ante, g.win_ante, g.round
    snap.dollars, snap.chips = g.dollars, g.chips
    local cr = g.current_round or {}
    snap.hands_left, snap.discards_left = cr.hands_left, cr.discards_left
    local b = g.blind
    if b and b.name and b.name ~= '' then
      local boss = b.config and b.config.blind and b.config.blind.boss
      snap.blind = {
        name = b.loc_name or b.name, chips = b.chips, boss = boss and true or false,
        colour = hex(b.config and b.config.blind and b.config.blind.boss_colour) or false,
      }
    end
    snap.deck = G.deck and #G.deck.cards or 0
    -- The draw pile, for the panel's deck tracker: "card|enhancement|seal|edition",
    -- where card is "S14" for the ace of spades or "X" for a stone card (no
    -- rank or suit), e.g. "H7|glass|Red|" or "D12|||foil".
    local draw = {}
    for _, card in ipairs(G.deck and G.deck.cards or {}) do
      local b = card.base
      local key = card.config and card.config.center and card.config.center.key or 'c_base'
      local enh = key ~= 'c_base' and key:gsub('^m_', '') or ''
      local id = (enh == 'stone' and 'X') or (b and b.suit and b.id and b.suit:sub(1, 1) .. b.id)
      if id then
        draw[#draw + 1] = id .. '|' .. enh .. '|' .. (card.seal or '') .. '|' .. (card.edition and card.edition.type or '')
      end
    end
    snap.draw = draw
    snap.deck_total = G.playing_cards and #G.playing_cards or 0
    local hands = {}
    for name, h in pairs(g.hands or {}) do
      if h.visible then
        local ok, label = pcall(localize, name, 'poker_hands')
        hands[#hands + 1] = { key = name, name = ok and label or name, order = h.order, level = h.level, chips = h.chips, mult = h.mult, played = h.played }
      end
    end
    table.sort(hands, function(x, y) return x.order < y.order end)
    snap.hands = hands
    snap.royal_flushes = g.royale_royal_flushes or 0
    snap.jokers = cards(G.jokers)
    snap.joker_limit = G.jokers and G.jokers.config.card_limit or 5
    snap.consumables = cards(G.consumeables)
    snap.consumable_limit = G.consumeables and G.consumeables.config.card_limit or 2
    local vouchers = {}
    for key in pairs(g.used_vouchers or {}) do
      local c = G.P_CENTERS[key]
      if c then
        local ok, name = pcall(localize, { type = 'name_text', key = key, set = 'Voucher' })
        vouchers[#vouchers + 1] = { order = c.order or 0, name = key .. '|' .. (ok and name or c.name) }
      end
    end
    table.sort(vouchers, function(x, y) return x.order < y.order end)
    -- "v_grabber|Grabber": the key lets the panel show both tiers as one ("Grabber II").
    for i, v in ipairs(vouchers) do vouchers[i] = v.name end
    snap.vouchers = vouchers
    return snap
  end

  local function send_snapshot()
    if not udp then return end
    local now = love.timer.getTime()
    if not companion.port then
      if now - companion.look < 3 then return end
      companion.look = now
      local s = love.filesystem.read('royale_companion_port')
      companion.port = s and tonumber(s)
      if not companion.port then return end
    end
    if now - companion.check < 0.5 then return end
    companion.check = now
    local t0 = love.timer.getTime()
    local ok, snap = pcall(snapshot)
    if not ok then snap = { stage = 'error', error = tostring(snap) } end
    local json = enc(snap)
    local ms = (love.timer.getTime() - t0) * 1000
    if ms > 2 then print(string.format('[Royale] slow snapshot: %.1f ms', ms)) end
    if json == companion.last and now - companion.sent < 3 then return end
    companion.last, companion.sent = json, now
    udp:sendto(json, '127.0.0.1', companion.port)
  end
  local function draw_toast()
    if not toast.text then return end
    local now = love.timer.getTime()
    toast.t = toast.t or now
    local age, life = now - toast.t, 3.5
    if age > life then toast.text = nil return end
    local a = math.max(0, math.min(1, age / 0.25, (life - age) / 0.5))
    local w, h = love.graphics.getDimensions()
    local font = (G and G.LANG and G.LANG.font and G.LANG.font.FONT) or love.graphics.getFont()
    local th = h * 0.03
    local scale = th / font:getHeight()
    local pad = th * 0.45
    local bw, bh = font:getWidth(toast.text) * scale + pad * 2.6, th + pad * 1.6
    local x, y = (w - bw) / 2, h * 0.025
    love.graphics.push('all')
    love.graphics.setCanvas()
    love.graphics.setShader()
    love.graphics.origin()
    love.graphics.setColor(0.12, 0.13, 0.2, 0.9 * a)
    love.graphics.rectangle('fill', x, y, bw, bh, bh * 0.3)
    love.graphics.setColor(1, 0.83, 0.35, a)
    love.graphics.setLineWidth(math.max(1, h * 0.002))
    love.graphics.rectangle('line', x, y, bw, bh, bh * 0.3)
    love.graphics.setColor(1, 1, 1, a)
    love.graphics.setFont(font)
    love.graphics.print(toast.text, x + pad * 1.3, y + pad * 0.8, 0, scale, scale)
    love.graphics.pop()
  end

  -- Balatro's own love.run never clears the screen, and its CRT shader tilts
  -- the final image toward the cursor (the last touch), uncovering a sliver
  -- at the far edge. Desktop drivers keep the previous frame there (black),
  -- but Android rotates through buffers with undefined contents, so stale
  -- frames show through. Clear the backbuffer after every present, as stock
  -- love.run does each frame; on tiled GPUs this is also cheaper than
  -- loading the old buffer.
  -- Errors in these extras must never stop the game; each is logged once.
  local reported = {}
  local function guarded(name, f)
    local ok, err = pcall(f)
    if not ok and not reported[name] then
      reported[name] = true
      print('[Royale] ' .. name .. ': ' .. tostring(err))
    end
  end

  -- "Simple screen shader": on some GPUs (Pixel phones with Tensor chips,
  -- some MediaTek tablets) Balatro's CRT shader draws a black oval over half
  -- the screen. When the option is on, the final image is drawn with a small
  -- shader that does only what the CRT shader does with the CRT setting at 0:
  -- its contrast correction and the soft black edge. Scanlines, bloom and the
  -- tilt toward the cursor are left out.
  do
    local simple
    local setShader = love.graphics.setShader
    love.graphics.setShader = function(shader, ...)
      if royale.simple_shader and shader ~= nil and G and G.SHADERS and shader == G.SHADERS['CRT'] then
        if simple == nil then
          local ok, s = pcall(love.graphics.newShader, [[
vec4 effect(vec4 color, Image tex, vec2 tc, vec2 pc)
{
    vec4 t = Texel(tex, tc);
    vec2 c = abs(tc * 2.0 - vec2(1.0)) - vec2(0.01);
    float mask = (1.0 - smoothstep(0.99, 1.0, c.x)) * (1.0 - smoothstep(0.99, 1.0, c.y));
    vec3 rgb = (t.rgb - vec3(0.55)) * 1.14 + vec3(0.5);
    return vec4(rgb, 1.0) * mask;
}
]])
          if ok then simple = s else simple = false; print('[Royale] simple shader: ' .. tostring(s)) end
        end
        if simple then return setShader(simple) end
      end
      return setShader(shader, ...)
    end
  end

  -- The current Graphics settings, for the launcher's Graphics section:
  -- written to the save folder whenever they change (checked once a second).
  local gfx_file = { at = -1e9, last = nil }
  local function write_gfx()
    local now = love.timer.getTime()
    if now - gfx_file.at < 1 then return end
    gfx_file.at = now
    local st = gfx_state()
    if not st then return end
    local json = string.format('{"shadows":%s,"smoothing":%s,"crt":%d,"bloom":%s,"contrast":%s,"motion":%s,"shake":%d}',
      tostring(st.shadows), tostring(st.smoothing), math.floor((tonumber(st.crt) or 70) + 0.5), tostring(st.bloom),
      tostring(st.contrast), tostring(st.motion), math.floor((tonumber(st.shake) or 50) + 0.5))
    if json ~= gfx_file.last then
      love.filesystem.write('royale_gfx.json', json)
      gfx_file.last = json
    end
  end

  local present = love.graphics.present
  love.graphics.present = function(...)
    guarded('poll', poll)
    guarded('gfx', write_gfx)
    guarded('companion', send_snapshot)
    guarded('toast', draw_toast)
    present(...)
    love.graphics.clear(0, 0, 0, 1)
  end
end

-- Called by game.lua right after the startup profile loads (SOURCE_FIXES).
--
-- The tutorial flag lives in settings.jkr, which is per device and not synced,
-- so a fresh install with Cloud saves would replay the tutorial. Treat a
-- profile that has already played rounds as past it.
function balatro_royale_after_profile()
  local s = G.SETTINGS
  -- "Limit to 60 Hz": the app also asks Android for a 60 Hz display mode,
  -- but some devices (the AYN Thor among them) keep the panel at 120 Hz
  -- regardless. Balatro's own frame limiter makes the cap hold either way.
  if royale.cap_60 then G.FPS_CAP = 60 end

  -- Graphics settings changed in the launcher since the last start.
  if type(royale.gfx) == 'table' then
    for k, v in pairs(royale.gfx) do pcall(set_gfx, k, v) end
  end

  -- Balatro batches save writes (every 30 s on Android). Kept as is: each
  -- write copies the save tables on the game thread, and the flush when the
  -- game goes to the background already covers closing from the app switcher.
  if royale.skip_intro ~= nil then s.skip_splash = royale.skip_intro and 'Yes' or 'No' end
  if not s.tutorial_complete then
    local p = G.PROFILES and G.PROFILES[s.profile or 1]
    local c = p and p.career_stats
    if c and ((c.c_rounds or 0) > 0 or (c.c_wins or 0) > 0) then
      s.tutorial_complete = true
      s.tutorial_progress = nil
    end
  end
  -- A brand-new profile has no tutorial state until the game's first update
  -- creates it, and the main menu reads it: skipping the intro straight to
  -- the menu would crash. (On PC the option only exists after a first run.)
  if not s.tutorial_complete and not s.tutorial_progress then s.skip_splash = 'No' end
end

-- Sends Balatro's queued saves to its save thread now, as Game:update does
-- when its save timer is up. The thread keeps running while the app is in
-- the background, so the files are written even though the game loop stops.
local function flush_saves()
  local fh = G and G.FILE_HANDLER
  local sm = G and G.SAVE_MANAGER
  if not (fh and fh.update_queued and sm and sm.channel) then return false end
  if fh.metrics then
    sm.channel:push({ type = 'save_metrics', save_metrics = G.ARGS.save_metrics })
  end
  if fh.progress then
    sm.channel:push({ type = 'save_progress', save_progress = G.ARGS.save_progress })
  elseif fh.settings then
    sm.channel:push({ type = 'save_settings', save_settings = G.ARGS.save_settings,
      profile_num = G.SETTINGS.profile, save_profile = G.PROFILES[G.SETTINGS.profile] })
  end
  if fh.run then
    sm.channel:push({ type = 'save_run', save_table = G.ARGS.save_run, profile_num = G.SETTINGS.profile })
    G.SAVED_GAME = nil
  end
  fh.force = false
  fh.last_sent_stage = G.STAGE
  fh.last_sent_time = G.TIMERS.UPTIME
  fh.last_sent_pause = G.SETTINGS.paused
  fh.settings, fh.progress, fh.metrics, fh.run = nil, nil, nil, nil
  return true
end

-- Called at the end of main.lua, once every game class exists.
function balatro_royale_after_main()
  -- Android may end a backgrounded app at any time (or the player swipes it
  -- away in the app switcher), and the game loop is frozen while in the
  -- background, so write pending saves the moment the game loses focus.
  if love.system.getOS() == 'Android' then
    for _, name in ipairs({ 'focus', 'visible' }) do
      local prev = love[name]
      love[name] = function(on, ...)
        if not on then
          local ok, flushed = pcall(flush_saves)
          if ok and flushed then print('[Royale] saves written on ' .. name .. ' loss') end
        end
        if prev then return prev(on, ...) end
      end
    end
  end

  -- Royal flushes played this run. The game scores them as a Straight Flush
  -- and only names them in the hand's display text, so count them as each
  -- hand is played. Stored in G.GAME, so the count saves with the run.
  if G.FUNCS.evaluate_play and G.FUNCS.get_poker_hand_info then
    local evaluate = G.FUNCS.evaluate_play
    G.FUNCS.evaluate_play = function(...)
      pcall(function()
        local _, _, _, _, disp = G.FUNCS.get_poker_hand_info(G.play.cards)
        if disp == 'Royal Flush' then
          G.GAME.royale_royal_flushes = (G.GAME.royale_royal_flushes or 0) + 1
        end
      end)
      return evaluate(...)
    end
  end

  -- "Quit to Launcher" at the bottom of the pause menu during a run (the
  -- menu B, Start and Back open). The menu's list is passed to
  -- create_UIBox_generic_options with holes for absent buttons, so the
  -- button is added there.
  if balatro_royale_quit and create_UIBox_options and create_UIBox_generic_options then
    G.FUNCS.royale_quit_to_launcher = function() balatro_royale_quit() end
    local options = create_UIBox_options
    create_UIBox_options = function(...)
      if G.STAGE ~= G.STAGES.RUN then return options(...) end
      local generic = create_UIBox_generic_options
      create_UIBox_generic_options = function(args)
        create_UIBox_generic_options = generic
        if args and args.contents then
          local list = {}
          for i = 1, table.maxn(args.contents) do
            if args.contents[i] then list[#list + 1] = args.contents[i] end
          end
          list[#list + 1] = UIBox_button{ label = { 'Quit to Launcher' }, button = 'royale_quit_to_launcher',
            minw = 5, colour = G.C.BLUE }
          args.contents = list
        end
        return generic(args)
      end
      local ok, t = pcall(options, ...)
      create_UIBox_generic_options = generic
      if not ok then error(t, 0) end
      return t
    end
  end

  -- B during a run, when nothing else claims it, opens the pause menu (as
  -- Start and Android's Back already do). "Claimed": a button labelled B on
  -- screen, or cards selected in hand (then B deselects them, as usual).
  if royale.b_pause and Controller and Controller.button_press_update then
    local press = Controller.button_press_update
    Controller.button_press_update = function(self, button, dt)
      if button == 'b' and G.STAGE == G.STAGES.RUN and not G.OVERLAY_MENU
          and not G.SETTINGS.paused and not self.locked
          and not (self.locks and self.locks.frame) and G.FUNCS.options then
        local reg = self.button_registry and self.button_registry.b
        local claimed = reg and reg[1] and not reg[1].node.under_overlay
        local selected = G.hand and G.hand.highlighted and #G.hand.highlighted > 0
        if not claimed and not selected then
          G.FUNCS.options()
          return
        end
      end
      return press(self, button, dt)
    end
  end
end
""".trimStart()

    /** GLES-only: default precision for unqualified locals, matching the highp uniforms. */
    private const val GLES_PRECISION =
        "\n#ifdef GL_ES\n\tprecision MY_HIGHP_OR_MEDIUMP float;\n#endif"

    /** The shaders that share the MY_HIGHP_OR_MEDIUMP header and colour effect() signature. */
    private val HIGHP_SHADERS = listOf(
        "background", "booster", "debuff", "dissolve", "flame", "flash", "foil", "holo",
        "hologram", "negative", "negative_shine", "played", "polychrome", "splash", "voucher",
    )

    private val SHADER_FIXES: Map<String, List<Pair<String, String>>> =
        buildMap<String, List<Pair<String, String>>> {
            val colourEffect =
                "vec4 effect( vec4 colour, Image texture, vec2 texture_coords, vec2 screen_coords )" to
                    "mediump vec4 effect( mediump vec4 colour, Image texture, mediump vec2 texture_coords, mediump vec2 screen_coords )"
            for (name in HIGHP_SHADERS) {
                put("resources/shaders/$name.fs", listOf(
                    "#define MY_HIGHP_OR_MEDIUMP highp" to "#define MY_HIGHP_OR_MEDIUMP highp$GLES_PRECISION",
                    "#define MY_HIGHP_OR_MEDIUMP mediump" to "#define MY_HIGHP_OR_MEDIUMP mediump$GLES_PRECISION",
                    colourEffect,
                ))
            }
            put("resources/shaders/CRT.fs", listOf(
                "#define MY_HIGHP_OR_MEDIUMP highp" to "#define MY_HIGHP_OR_MEDIUMP highp$GLES_PRECISION",
                "#define MY_HIGHP_OR_MEDIUMP mediump" to "#define MY_HIGHP_OR_MEDIUMP mediump$GLES_PRECISION",
                "vec4 effect(vec4 color, Image tex, vec2 tc, vec2 pc)" to
                    "mediump vec4 effect(mediump vec4 color, Image tex, mediump vec2 tc, mediump vec2 pc)",
            ))
            put("resources/shaders/gold_seal.fs", listOf(
                "vec4 effect( vec4 color, Image texture, vec2 texture_coords, vec2 screen_coords )" to
                    "#ifdef GL_ES\n" +
                    "\t#if defined(VERTEX) || __VERSION__ > 100 || defined(GL_FRAGMENT_PRECISION_HIGH)\n" +
                    "\t\tprecision highp float;\n" +
                    "\t#endif\n" +
                    "#endif\n" +
                    "mediump vec4 effect( mediump vec4 color, Image texture, mediump vec2 texture_coords, mediump vec2 screen_coords )",
            ))
            for (name in listOf("skew", "vortex")) {
                put("resources/shaders/$name.fs", listOf(
                    "vec4 position( mat4 transform_projection, vec4 vertex_position )" to
                        "#ifdef GL_ES\n\tprecision highp float;\n#endif\n" +
                        "vec4 position( mat4 transform_projection, vec4 vertex_position )",
                ))
            }
        }

    /**
     * Small source fixes, applied as exact text replacements so a game update
     * that changes the code simply leaves them out.
     *
     * controller.lua: a controller press that reaches the game before its
     * first Controller:update (pressing A to leave the sign-in screen, or a
     * pad connecting during boot) calls update_focus before nodes_at_cursor
     * exists, and the game stops with "bad argument #1 to 'ipairs'".
     *
     * game.lua: after the startup profile loads, skip the tutorial if that
     * profile (synced from Steam Cloud) has already played.
     *
     * UI_definitions.lua: Game Speed gains 8x and 16x.
     *
     * resources/shaders: LÖVE prepends "precision mediump float;" to GLES
     * shaders (wrap_GraphicsShader.lua), so every local a shader leaves
     * unqualified runs in mediump on Android while desktop OpenGL runs it in
     * full float. The shaders mark their uniforms highp through
     * MY_HIGHP_OR_MEDIUMP; flame.fs works with values around ±5000 and sums
     * them in a loop, so in half floats it jumped in blocks and flickered.
     * The card, dissolve and flash shaders have the same unqualified locals
     * and quietly ran at lower precision than on desktop. Raise the GLES
     * default precision to match the uniforms (guarded by #ifdef GL_ES so
     * desktop GLSL is untouched) and give effect() the mediump signature
     * LÖVE's generated prototype declares. Same fix as balatro-mobile-maker
     * PR #35 and balatro-mobile-builder's shader patches.
     */
    private val SOURCE_FIXES = SHADER_FIXES + mapOf(
        "game.lua" to listOf(
            "    self:load_profile(G.SETTINGS.profile or 1)\n" to
                "    self:load_profile(G.SETTINGS.profile or 1)\n" +
                "    if balatro_royale_after_profile then balatro_royale_after_profile() end\n",
        ),
        "functions/UI_definitions.lua" to listOf(
            "options = {0.5, 1, 2, 4}, opt_callback = 'change_gamespeed', current_option = (G.SETTINGS.GAMESPEED == 0.5 and 1 or G.SETTINGS.GAMESPEED == 4 and 4 or G.SETTINGS.GAMESPEED + 1)" to
                "options = {0.5, 1, 2, 4, 8, 16}, opt_callback = 'change_gamespeed', current_option = (({[0.5] = 1, [1] = 2, [2] = 3, [4] = 4, [8] = 5, [16] = 6})[G.SETTINGS.GAMESPEED] or 2)",
        ),
        "engine/controller.lua" to listOf(
            "ipairs(self.nodes_at_cursor)" to "ipairs(self.nodes_at_cursor or {})",
        ),
    )

    fun isPatched(love: File): Boolean = runCatching {
        ZipFile(love).use { zip ->
            val e = zip.getEntry(PATCH_FILE) ?: return false
            zip.getInputStream(e).bufferedReader().use { it.readLine() } == PATCH_ID
        }
    }.getOrDefault(false)

    /** Copies [src] to [dest] with the patch added and main.lua requiring it. */
    fun writePatched(src: File, dest: File) {
        ZipFile(src).use { zip ->
            ZipOutputStream(dest.outputStream().buffered(1 shl 16)).use { out ->
                for (entry in zip.entries().asSequence()) {
                    if (entry.name == PATCH_FILE || entry.name == LEGACY_PREFIX + "patch.lua") continue
                    out.putNextEntry(ZipEntry(entry.name).apply { time = entry.time })
                    if (entry.name == "main.lua") {
                        val main = zip.getInputStream(entry).use { it.readBytes() }.toString(Charsets.UTF_8)
                            .replace(LEGACY_PREFIX, PREFIX)
                        val require = "require \"${PATCH_FILE.removeSuffix(".lua")}\"\n"
                        var text = if (main.startsWith(require)) main else require + main
                        if (AFTER_MAIN !in text) text += AFTER_MAIN
                        out.write(text.toByteArray())
                    } else if (entry.name in SOURCE_FIXES) {
                        var text = zip.getInputStream(entry).use { it.readBytes() }.toString(Charsets.UTF_8)
                            .replace(LEGACY_PREFIX, PREFIX)
                        // Re-patching an already patched copy must not apply a fix twice.
                        for ((from, to) in SOURCE_FIXES.getValue(entry.name)) if (to !in text) text = text.replace(from, to)
                        out.write(text.toByteArray())
                    } else if (!entry.isDirectory) {
                        zip.getInputStream(entry).use { it.copyTo(out, 1 shl 16) }
                    }
                    out.closeEntry()
                }
                out.putNextEntry(ZipEntry(PATCH_FILE))
                out.write(PATCH_LUA.toByteArray())
                out.closeEntry()
            }
        }
    }
}
