-- Stand-in for Balatro in emulator tests. It holds no game code or art.
-- The launcher patches it like the real game. The patch's own run-info
-- sender is kept quiet (it needs the real game), and this stub sends the
-- second-screen panel whatever test snapshot is in the save folder:
--   royale_test_snapshot.json   (no file: the panel shows "no run")
local socket = require('socket')
local PORT_FILE, TEST_FILE = 'royale_companion_port', 'royale_test_snapshot.json'

local read = love.filesystem.read
love.filesystem.read = function(name, ...)
  if name == PORT_FILE then return nil end -- hides the panel from the patch
  return read(name, ...)
end

local udp, port, last, font = socket.udp(), nil, 0, nil
udp:setsockname('127.0.0.1', 0) -- as the patch does
udp:settimeout(0)
function love.load() font = love.graphics.newFont(40) end

function love.update()
  local now = love.timer.getTime()
  if now - last < 0.5 then return end
  last = now
  port = port or tonumber(read(PORT_FILE) or '')
  if not port then return end
  local snap = love.filesystem.getInfo(TEST_FILE) and read(TEST_FILE) or '{"stage":"menu"}'
  udp:sendto(snap, '127.0.0.1', port)
end

function love.draw()
  local w, h = love.graphics.getDimensions()
  love.graphics.clear(0.10, 0.22, 0.18)
  love.graphics.setFont(font)
  local test = love.filesystem.getInfo(TEST_FILE) and 'test snapshot loaded' or 'no test snapshot'
  love.graphics.printf('Balatro Royale test stub\n' .. w .. ' x ' .. h .. '\n' .. test, 0, h / 2 - 75, w, 'center')
end

-- The patch hooks into the real game after main.lua; there is none here.
balatro_royale_after_main = nil
