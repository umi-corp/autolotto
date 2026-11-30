package com.umicorp.autolotto.charge

/**
 * m.dhlottery.co.kr 충전 화면(`/mypage/mndpChrg`)과 nProtect 키패드 팝업(`#withdrawPwdP`)용 스크립트.
 * 구조는 2026-11-30 POC·P1·P3에서 실측한 DOM(`.keybox.on` 점, `img.kpd-data` 칸, `.msgPop` 알림 레이어)을 따른다.
 */
internal object PageScripts {
    private const val POPUP = "#withdrawPwdP"
    private const val KEYPAD = "#nppfs-keypad-ecpassword"

    /** 페이지가 selectSmrtChrgInfo.do 응답으로 props 를 채웠는가. */
    const val SITE_FLAGS_LOADED = "typeof MndpChrgM!=='undefined'&&MndpChrgM.props.easyChargeUse!==''"

    const val SITE_FLAGS =
        """JSON.stringify({use: MndpChrgM.props.easyChargeUse, maint: MndpChrgM.props.easyChargeMaintenaceUseYn})"""

    /** 렌더된 "※ 오늘 충전 가능 금액 : 130,000"(정적 HTML 값이 아니라 페이지 스크립트가 계산해 넣은 값). */
    const val AVAILABLE_AMOUNT = """(function(){var e=document.querySelector('#availableEasyAmt'); return e? e.innerText : '';})()"""

    fun selectAmount(amount: Int) = """
        (function(){var s=document.querySelector('select#EcAmt'); if(!s) return '';
          s.value='$amount'; s.dispatchEvent(new Event('change',{bubbles:true})); return s.value;})()
    """.trimIndent()

    const val PRESS_CHARGE = """
        (function(){var b=[...document.querySelectorAll('.btn-rec01')].find(function(e){return e.offsetParent});
          if(!b) return 'no-button'; b.click(); return 'clicked';})()
    """

    /**
     * 키패드 팝업이 실제로 제출할 금액. `fn_withdrawPwd` 가 보내는 `withdrawPwdP.requestParams.sEcAmt` 를 읽는다
     * (sessionStorage 원본은 팝업을 띄운 뒤 사이트가 비운다 — 2026-11-30 Y700 실측).
     */
    const val POPUP_AMOUNT = """(function(){try{return String(withdrawPwdP.requestParams.sEcAmt);}catch(e){return '';}})()"""

    /** 키패드 준비 완료 = 팝업 표시 + 스프라이트 그림 로드 + 칸 12개 배치. */
    const val KEYPAD_READY = """(function(){var k=document.querySelector('$KEYPAD'); if(!k||!k.offsetParent) return false;
        var img=k.querySelector('img.kpd-image-button'); if(!img||!img.complete||img.naturalWidth==0) return false;
        return [...k.querySelectorAll('img.kpd-data')].filter(function(e){return e.getBoundingClientRect().width>0}).length==12;})()"""

    /** 키패드·칸 사각형(CSS px, 뷰포트 기준)과 innerWidth. 칸은 위→아래, 왼→오른 순. */
    const val KEYPAD_LAYOUT = """
        (function(){var k=document.querySelector('$KEYPAD'); var r=function(e){var b=e.getBoundingClientRect(); return [b.left,b.top,b.width,b.height];};
          var keys=[...k.querySelectorAll('img.kpd-data')].filter(function(e){return e.getBoundingClientRect().width>0})
            .map(function(e){var a=e.getAttribute('data-action')||''; return {kind: a.indexOf('data:')==0?'data':a.replace('action:',''), rect:r(e)};})
            .sort(function(a,b){return (a.rect[1]-b.rect[1])||(a.rect[0]-b.rect[0]);});
          return JSON.stringify({innerWidth: innerWidth, keypad: r(k), keys: keys});})()
    """

    /** 스프라이트 PNG(data URL), 스프라이트 img 사각형, 숫자 칸 사각형. 좌표는 CSS px. */
    const val SPRITE_DUMP = """
        (function(){var k=document.querySelector('$KEYPAD'); var img=k.querySelector('img.kpd-image-button');
          var r=function(e){var b=e.getBoundingClientRect(); return [b.left,b.top,b.width,b.height];};
          var c=document.createElement('canvas'); c.width=img.naturalWidth; c.height=img.naturalHeight; c.getContext('2d').drawImage(img,0,0);
          var keys=[...k.querySelectorAll('img.kpd-data')].filter(function(e){return e.getBoundingClientRect().width>0})
            .filter(function(e){return (e.getAttribute('data-action')||'').indexOf('data:')==0})
            .sort(function(a,b){var p=a.getBoundingClientRect(), q=b.getBoundingClientRect(); return (p.top-q.top)||(p.left-q.left);}).map(r);
          return JSON.stringify({png:c.toDataURL('image/png'), img:r(img), keys:keys});})()
    """

    /**
     * slot 번째 숫자 칸 중심에서 터치를 받을 요소가 그 칸 자신인가. nProtect 는 방금 누른 칸 위에 터치 효과를 500ms
     * 덮고 그 위에 떨어진 터치를 조용히 버린다(POC 실측: 같은 칸 420ms 재탭 유실).
     */
    fun digitKeyFree(slot: Int) = """(function(){var k=document.querySelector('$KEYPAD'); if(!k) return false;
        var keys=[...k.querySelectorAll('img.kpd-data')].filter(function(e){return e.getBoundingClientRect().width>0}).sort(function(a,b){
          var p=a.getBoundingClientRect(), q=b.getBoundingClientRect(); return (p.top-q.top)||(p.left-q.left);})
          .filter(function(e){return (e.getAttribute('data-action')||'').indexOf('data:')==0});
        var e=keys[$slot]; if(!e) return false; var b=e.getBoundingClientRect();
        return document.elementFromPoint(b.left+b.width/2, b.top+b.height/2)===e;})()"""

    /** 마스킹 칸에 찍힌 점 개수. 팝업이 없으면 -1. */
    const val DOTS = """(function(){var p=document.querySelector('$POPUP'); return p? p.querySelectorAll('.keybox.on').length : -1;})()"""

    /**
     * 보이는 알림 레이어(.msgPop) 문구, 처리 지연 팝업(`withdrawCheckP`, '간편충전 확인 요청') 여부,
     * 그 밖에 보이는 팝업 수. 키패드 팝업 자신은 셈하지 않는다.
     */
    const val POPUPS = """
        (function(){var vis=function(e){return e.offsetParent!==null};
          var a=[...document.querySelectorAll('.msgPop')].filter(vis).map(function(e){return e.innerText.replace(/\s+/g,' ').replace(/^알림\s*/,'').replace(/\s*확인$/,'').trim()}).filter(function(t){return t.length>0});
          var o=[...document.querySelectorAll('.popup-wrap, .pop-up-wrapper')].filter(vis)
            .filter(function(e){return !e.classList.contains('msgPop') && !e.closest('.msgPop') && e.id!=='withdrawPwdP' && !e.closest('#withdrawPwdP')});
          var d=o.filter(function(e){return e.closest('#withdrawCheckP') || e.innerText.indexOf('간편충전 확인 요청')>=0});
          return JSON.stringify({alert:a.join(' / '), delay:d.length>0, others:o.length-d.length});})()
    """

    /** 처리 지연 팝업(`withdrawCheckP`)의 '간편충전 확인 요청'(`#step2`). 충전을 완료시킬 수 있는 쓰기 동작(D5: 한 번만). */
    const val TAP_DELAY_CONFIRM = """(function(){var b=document.querySelector('#withdrawCheckP #step2'); if(!b) return false; b.click(); return true;})()"""

    const val CLOSE_POPUP = """(function(){var b=document.querySelector('$POPUP .btn-pop-close'); if(b) b.click(); return !!b;})()"""
    const val POPUP_GONE = """!document.querySelector('$POPUP')"""

    /**
     * `ecAccountWithdraw.do` 요청 시작과 응답의 코드성 필드만 window 에 남긴다(응답만 읽고 요청 본문은 읽지 않는다).
     * 결과·재시도 여부·이름에 code 가 든 32자 이내 값만 — 개인정보 없이 실패 원인을 코드로 구분하려는 것(SPEC 결과별 동작).
     */
    const val SUBMIT_HOOK = """
        (function(){if(window.__acHook) return true; window.__acHook=true; window.__acSubmit=null;
          var P=XMLHttpRequest.prototype, open=P.open, send=P.send;
          P.open=function(m,u){this.__acUrl=String(u||''); return open.apply(this,arguments);};
          P.send=function(){var x=this;
            if((x.__acUrl||'').indexOf('ecAccountWithdraw.do')>=0){ window.__acSubmit={started:true, code:null};
              x.addEventListener('load',function(){try{var d=JSON.parse(x.responseText); var r=(d&&d.data&&d.data.doznCallResult)||{};
                var f=['result='+r.result,'retryCall='+r.retryCall,'resultCode='+(d?d.resultCode:null)];
                for(var k in r){ if(/code/i.test(k) && String(r[k]).length<=32) f.push(k+'='+r[k]); }
                window.__acSubmit.code=f.join(',');}catch(e){ window.__acSubmit.code='unparsed'; }}); }
            return send.apply(this,arguments);};
          return true;})()
    """

    const val SUBMIT_STATE = """JSON.stringify(window.__acSubmit===undefined? {hook:false} : {hook:!!window.__acHook, submit:window.__acSubmit})"""
}
