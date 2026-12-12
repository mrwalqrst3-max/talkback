-- Acceptance test for facade argument tolerance.
-- Every call below passes something that is not a node where a node is expected.
-- None of them may throw; each should fall back to the focused node and be logged.

service.speak("tolerance test")
service.speak(0x7f010001)            -- a resource id must not be spoken as a number

local t1 = service.getText("not a node")
service.speak("getText with a string returned " .. tostring(#t1) .. " characters")

local clicked = service.click("not a node")
service.speak("click with a string returned " .. tostring(clicked))

local n = service.findFocusView()
service.speak("findFocusView returned " .. tostring(n ~= nil))

local missing = service.findAccessibilityNodeInfoByText("text that cannot exist 12345", 0)
service.speak("missing node is " .. tostring(missing == nil))

return true
