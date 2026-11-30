package com.umicorp.autolotto.chargepoc

/** m.dhlottery.co.kr 충전 화면(`/mypage/mndpChrg`)과 nProtect 키패드 팝업(`#withdrawPwdP`)용 스크립트. */
object PageScripts {
    const val POPUP = "#withdrawPwdP"
    const val KEYPAD = "#nppfs-keypad-ecpassword"

    /** 페이지가 selectSmrtChrgInfo.do 응답으로 props 를 채운 뒤에만 판정한다. */
    const val SITE_FLAGS_LOADED = "MndpChrgM.props.easyChargeUse!==''"

    /** 간편충전 사용 가능·점검 아님 여부. */
    const val SITE_FLAGS = """JSON.stringify({use: MndpChrgM.props.easyChargeUse, maint: MndpChrgM.props.easyChargeMaintenaceUseYn})"""

    fun selectAmount(amount: Int) = """
        (function(){var s=document.querySelector('select#EcAmt'); s.value='$amount';
          s.dispatchEvent(new Event('change',{bubbles:true})); return s.value;})()
    """.trimIndent()

    const val PRESS_CHARGE = """
        (function(){var b=[...document.querySelectorAll('.btn-rec01')].find(function(e){return e.offsetParent});
          if(!b) return 'no-button'; b.click(); return 'clicked';})()
    """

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

    /** [KEYPAD_LAYOUT] 순서로 slot 번째 숫자 칸의 중심에서 터치를 받을 요소가 그 칸 자신인가(터치 효과 오버레이가 걷혔나). */
    fun digitKeyFree(slot: Int) = """(function(){var k=document.querySelector('$KEYPAD');
        var keys=[...k.querySelectorAll('img.kpd-data')].filter(function(e){return e.getBoundingClientRect().width>0}).sort(function(a,b){
          var p=a.getBoundingClientRect(), q=b.getBoundingClientRect(); return (p.top-q.top)||(p.left-q.left);})
          .filter(function(e){return (e.getAttribute('data-action')||'').indexOf('data:')==0});
        var e=keys[$slot], b=e.getBoundingClientRect();
        return document.elementFromPoint(b.left+b.width/2, b.top+b.height/2)===e;})()"""

    /** 마스킹 칸에 찍힌 점 개수. 팝업이 없으면 -1. */
    const val DOTS = """(function(){var p=document.querySelector('$POPUP'); return p? p.querySelectorAll('.keybox.on').length : -1;})()"""

    /** 보이는 사이트 알림 레이어(.msgPop) 문구와, 키패드 팝업·알림 외에 보이는 다른 팝업 목록. */
    const val SITE_POPUPS = """
        (function(){var vis=function(e){return e.offsetParent!==null};
          var a=[...document.querySelectorAll('.msgPop')].filter(vis).map(function(e){return e.innerText.replace(/\s+/g,' ').replace(/^알림\s*/,'').replace(/\s*확인$/,'').trim()});
          var o=[...document.querySelectorAll('.popup-wrap, .pop-up-wrapper')].filter(vis)
            .filter(function(e){return !e.classList.contains('msgPop') && e.id!=='withdrawPwdP' && !e.closest('#withdrawPwdP') && !e.closest('.msgPop')})
            .map(function(e){return (e.id||e.className)+':'+e.innerText.replace(/\s+/g,' ').slice(0,60)});
          return JSON.stringify({alert:a.join(' / '), others:o});})()
    """
    const val CLOSE_ALERT = """(function(){var b=document.querySelector('#btnAlertPop'); if(b&&b.offsetParent) b.click(); return !!b;})()"""

    const val CLOSE_POPUP = """(function(){var b=document.querySelector('$POPUP .btn-pop-close'); if(b) b.click(); return !!b;})()"""
    const val POPUP_GONE = """!document.querySelector('$POPUP')"""

    /** 비동기 조회 결과를 window.__poc 에 남긴다(evaluateJavascript 는 Promise 를 기다리지 않는다). */
    const val FETCH_STATUS = """
        (function(){window.__poc=null; var h={headers:{'X-Requested-With':'XMLHttpRequest','Accept':'application/json'}};
          Promise.all([fetch('/mypage/selectUserMndp.do',h).then(function(r){return r.json()}),
                       fetch('/mypage/selectSmrtChrgInfo.do',h).then(function(r){return r.json()})])
          .then(function(a){window.__poc=JSON.stringify({balance:a[0].data.userMndp.crntEntrsAmt, charges:a[1].data.dlyMndpChrgNmtm});})
          .catch(function(e){window.__poc=JSON.stringify({error:String(e)});}); return true;})()
    """
    const val STATUS_READY = "window.__poc!==null"
    const val STATUS_VALUE = "window.__poc"
}
