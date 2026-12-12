-- hello-tts: the sample TalkBack plugin.
-- Speaks a short Arabic sentence, then reads the focused item the way Jieshuo scripts do.
-- It calls the facade both ways on purpose: service.method(...) and service:method(...) must
-- both reach the same facade instance.

service.speak("مرحبا، هذا ملحق تجريبي للـ TalkBack")
service.beep()
service:beep()

local n = node or service.getFocusView()
if n == nil then
  n = service:getFocusView()
end

if n ~= nil then
  local t = service.getText(n)
  if t == nil or #t == 0 then
    t = service:getText(n)
  end
  if t ~= nil and #t > 0 then
    service:speak(t)
  else
    service.speak("لا يوجد نص في العنصر الحالي")
  end
else
  service:speak("لا يوجد عنصر محدد")
end

return true
