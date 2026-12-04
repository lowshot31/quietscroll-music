'use strict';
// Fragments are local pairing capabilities, not website login credentials.
// An enabled extension at document_start consumes them before this script runs.
if(location.hash){history.replaceState(null,'',location.pathname);document.getElementById('status').textContent='확장 기능을 먼저 켠 뒤 앱에서 연결을 다시 시작해 주세요.';}
else document.getElementById('status').textContent='확장 기능이 켜져 있다면 로그인 화면으로 이동해요. 이동하지 않으면 아래 순서를 확인해 주세요.';
