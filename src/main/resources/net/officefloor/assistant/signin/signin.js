/*
 * Offers the application's seed users in its window, as a password manager
 * does. Clicking into a user name or password box shows them under it, and
 * choosing one fills both boxes, as typing would. The person then presses
 * Sign in, so the sign in page is used as people will use it.
 *
 * OfficeAssistant writes users.js beside this, defining OFFICEASSISTANT_SIGNIN
 * with the application's address and its seed users, each time it opens the
 * window. Being a content script, it runs apart from the page's own code, so
 * the page can never read them. They are development data, never a real
 * person's password.
 */
(function (signin) {
	'use strict';

	if (!signin || !Array.isArray(signin.users) || (signin.users.length === 0)) {
		return;
	}
	let origin;
	try {
		origin = new URL(signin.address).origin;
	} catch (ex) {
		return;
	}
	if (window.location.origin !== origin) {
		return; // only the application on this computer
	}

	const USER_TYPES = ['text', 'email', ''];

	function isShown(input) {
		return !input.disabled && !input.readOnly && (input.type !== 'hidden');
	}

	function isUserBox(input) {
		return (input instanceof HTMLInputElement) && USER_TYPES.includes(input.type) && isShown(input);
	}

	function isPasswordBox(input) {
		return (input instanceof HTMLInputElement) && (input.type === 'password') && isShown(input);
	}

	/**
	 * The user name and password boxes a box belongs to, found as a password
	 * manager finds them: a password box, and the user name box before it.
	 */
	function boxes(input) {
		const scope = input.form || input.ownerDocument;
		const inputs = Array.from(scope.querySelectorAll('input'));
		const at = inputs.indexOf(input);
		if (isPasswordBox(input)) {
			const before = inputs.slice(0, at).filter(isUserBox);
			return (before.length > 0) ? { username: before[before.length - 1], password: input } : null;
		}
		if (isUserBox(input)) {
			const password = inputs.slice(at + 1).find(isPasswordBox);
			return password ? { username: input, password } : null;
		}
		return null;
	}

	/**
	 * Fills a box as typing would, so the page sees the change.
	 */
	function fill(input, value) {
		const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set;
		setter.call(input, value);
		input.dispatchEvent(new Event('input', { bubbles: true }));
		input.dispatchEvent(new Event('change', { bubbles: true }));
	}

	// The list, in a layer of its own, hidden from what reads the page aloud
	// and from the AI's snapshot of it
	let host = null;
	let list = null;
	let shownFor = null;

	function hide() {
		if (host) {
			host.remove();
		}
		host = null;
		list = null;
		shownFor = null;
	}

	function place() {
		if (!host || !shownFor) {
			return;
		}
		const at = shownFor.getBoundingClientRect();
		host.style.left = at.left + 'px';
		host.style.top = (at.bottom + 2) + 'px';
		host.style.minWidth = at.width + 'px';
	}

	function show(input, found) {
		hide();
		const document = input.ownerDocument;
		host = document.createElement('div');
		host.setAttribute('aria-hidden', 'true');
		host.style.position = 'fixed';
		host.style.zIndex = '2147483647';
		const root = host.attachShadow({ mode: 'closed' });
		const style = document.createElement('style');
		style.textContent = ':host { all: initial; }'
			+ ' .list { font: 14px system-ui, sans-serif; background: #fff; color: #1f2328; border: 1px solid #c8ccd1;'
			+ ' border-radius: 6px; box-shadow: 0 4px 12px rgba(0, 0, 0, 0.18); padding: 4px 0; }'
			+ ' .title { padding: 4px 12px; font-size: 12px; color: #59636e; }'
			+ ' button { display: block; width: 100%; text-align: left; border: 0; background: none; padding: 6px 12px;'
			+ ' font: inherit; color: inherit; cursor: pointer; }'
			+ ' button:hover, button:focus { background: #eef2f7; outline: none; }'
			+ ' .groups { color: #59636e; }';
		root.appendChild(style);
		list = document.createElement('div');
		list.className = 'list';
		const title = document.createElement('div');
		title.className = 'title';
		title.textContent = 'Sign in as';
		list.appendChild(title);
		for (const user of signin.users) {
			const choice = document.createElement('button');
			choice.type = 'button';
			choice.textContent = user.username;
			if (Array.isArray(user.groups) && (user.groups.length > 0)) {
				const groups = document.createElement('span');
				groups.className = 'groups';
				groups.textContent = ', ' + user.groups.join(', ');
				choice.appendChild(groups);
			}
			// Keeps the box focused, so the list stays until chosen
			choice.addEventListener('mousedown', (event) => event.preventDefault());
			choice.addEventListener('click', () => choose(found, user));
			list.appendChild(choice);
		}
		root.appendChild(list);
		document.body.appendChild(host);
		shownFor = input;
		place();
	}

	function choose(found, user) {
		fill(found.username, user.username);
		fill(found.password, user.password);
		hide(); // the person presses Sign in
	}

	function offer(event) {
		const found = boxes(event.target);
		if (found) {
			if (shownFor !== event.target) {
				show(event.target, found);
			}
		} else {
			hide();
		}
	}

	document.addEventListener('focusin', offer);
	// Clicked again once the list was closed, such as with Escape
	document.addEventListener('click', (event) => {
		if (event.target !== host) {
			offer(event);
		}
	});
	document.addEventListener('focusout', (event) => {
		if (event.target === shownFor) {
			hide();
		}
	});
	document.addEventListener('keydown', (event) => {
		if (event.key === 'Escape') {
			hide();
		}
	});
	window.addEventListener('scroll', place, true);
	window.addEventListener('resize', place);

	// So its test can see what it does, in its own world apart from the page
	window.officeAssistantSignIn = {
		boxes,
		choices: () => list ? Array.from(list.querySelectorAll('button')) : [],
		hide
	};
})(typeof OFFICEASSISTANT_SIGNIN === 'undefined' ? undefined : OFFICEASSISTANT_SIGNIN);
