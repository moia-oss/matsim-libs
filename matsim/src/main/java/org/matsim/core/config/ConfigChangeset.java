/* *********************************************************************** *
 * project: org.matsim.*
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2026 by the members listed in the COPYING,        *
 *                   LICENSE and WARRANTY file.                            *
 * email           : info at matsim dot org                                *
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 *   This program is free software; you can redistribute it and/or modify  *
 *   it under the terms of the GNU General Public License as published by  *
 *   the Free Software Foundation; either version 2 of the License, or     *
 *   (at your option) any later version.                                   *
 *   See also COPYING, LICENSE and WARRANTY file                           *
 *                                                                         *
 * *********************************************************************** */

package org.matsim.core.config;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URL;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Applies a config file (format v2) as a <i>changeset</i> to an existing {@link Config}: every value in the file
 * overwrites the value in the config, everything else stays. A config written with
 * {@link ConfigUtils#writeMinimalConfig} is such a changeset relative to the defaults.
 * <p>
 * {@link ConfigUtils#loadConfig(Config, String)} cannot be used for this, because it <i>adds</i> every parameter set
 * it reads. A changeset instead merges:
 * <ul>
 * <li>A {@code <param>} sets the parameter in the module or parameter set it belongs to.</li>
 * <li>A {@code <parameterset type="T">} refers to the existing set of type T whose
 *     {@link ConfigGroup#getIdentifyingParameterNames() identifying parameters} have the values given in the file (a
 *     missing value matches an unset one). For types without identifying parameters it refers to the only set of that
 *     type. If there is none, the set is created and added, after removing the sets it
 *     {@link ConfigGroup#getParameterSetsReplacedBy replaces}.</li>
 * <li>{@code <parameterset type="T" remove="true">} removes the set it refers to.</li>
 * </ul>
 * Modules the config does not have yet are created, as {@link ConfigReader} does. Relative file names are resolved
 * against the context of the config, not the location of the changeset.
 */
public final class ConfigChangeset {

	private static final Logger log = LogManager.getLogger(ConfigChangeset.class);

	private static final String MODULE = "module";
	private static final String PARAMETER_SET = "parameterset";
	private static final String PARAMETER = "param";
	private static final String REMOVE = "remove";

	private final Config config;
	private final ConfigAliases aliases = new ConfigAliases();
	private final Deque<String> pathStack = new ArrayDeque<>();

	private ConfigChangeset(Config config) {
		this.config = config;
	}

	public static void apply(Config config, URL changeset) {
		Element root;
		try (InputStream in = changeset.openStream()) {
			DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
			// config files reference the online dtd; never fetch it
			factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
			root = factory.newDocumentBuilder().parse(in).getDocumentElement();
		} catch (IOException e) {
			throw new UncheckedIOException("Could not read config changeset " + changeset, e);
		} catch (SAXException | ParserConfigurationException e) {
			throw new IllegalArgumentException("Could not parse config changeset " + changeset, e);
		}
		if (!"config".equals(root.getTagName())) {
			throw new IllegalArgumentException("Config changeset " + changeset + " must have <config> as root element");
		}
		log.info("applying config changeset {}", changeset);
		new ConfigChangeset(config).applyModules(root);
	}

	private void applyModules(Element root) {
		for (Element element : children(root)) {
			requireTag(element, MODULE, "config");
			String name = aliases.resolveAlias(element.getAttribute("name"), pathStack);
			ConfigGroup module = config.getModule(name);
			if (module == null) {
				module = config.createModule(name);
			}
			pathStack.addFirst(name);
			applyGroup(module, element, name);
			pathStack.removeFirst();
		}
	}

	private void applyGroup(ConfigGroup target, Element element, String path) {
		for (Element child : children(element)) {
			switch (child.getTagName()) {
				case PARAMETER -> {
					String name = aliases.resolveAlias(child.getAttribute("name"), pathStack);
					String value = child.getAttribute("value");
					String previous = target.getParams().get(name);
					target.addParam(name, value);
					if (!Objects.equals(previous, value)) {
						log.info("  {}.{}: {} -> {}", path, name, previous, value);
					}
				}
				case PARAMETER_SET -> applyParameterSet(target, child, path);
				default -> throw new IllegalArgumentException(
						"Unexpected element <" + child.getTagName() + "> in config changeset at " + path);
			}
		}
	}

	private void applyParameterSet(ConfigGroup parent, Element element, String parentPath) {
		String type = aliases.resolveAlias(element.getAttribute("type"), pathStack);
		Map<String, String> params = directParams(element);
		ConfigGroup created = parent.createParameterSet(type);
		Map<String, String> ids = new LinkedHashMap<>();
		for (String id : created.getIdentifyingParameterNames()) {
			ids.put(id, params.get(id));
		}
		String path = parentPath + "." + type + (ids.isEmpty() ? "" : ids.toString());

		ConfigGroup existing = findSet(parent, type, ids, path);
		pathStack.addFirst(type);
		try {
			if (Boolean.parseBoolean(element.getAttribute(REMOVE))) {
				if (existing == null) {
					throw new IllegalArgumentException("Config changeset removes " + path + ", which does not exist");
				}
				parent.removeParameterSet(existing);
				log.info("  {}: removed", path);
			} else if (existing != null) {
				applyGroup(existing, element, path);
			} else {
				// fill before adding: groups may validate the set on add, e.g. by its mode
				applyGroup(created, element, path);
				for (ConfigGroup replaced : new ArrayList<>(parent.getParameterSetsReplacedBy(type))) {
					parent.removeParameterSet(replaced);
					log.info("  {}.{}: replaced by {}", parentPath, replaced.getName(), type);
				}
				parent.addParameterSet(created);
				log.info("  {}: added", path);
			}
		} finally {
			pathStack.removeFirst();
		}
	}

	private static ConfigGroup findSet(ConfigGroup parent, String type, Map<String, String> ids, String path) {
		List<ConfigGroup> candidates = new ArrayList<>(parent.getParameterSets(type));
		if (ids.isEmpty()) {
			if (candidates.size() > 1) {
				throw new IllegalArgumentException("Config changeset refers to " + path + ", but there are "
						+ candidates.size() + " sets of this type and it declares no identifying parameters");
			}
			return candidates.isEmpty() ? null : candidates.get(0);
		}
		List<ConfigGroup> matches = candidates.stream()
				.filter(set -> ids.entrySet().stream()
						.allMatch(id -> Objects.equals(normalize(id.getValue()), normalize(set.getParams().get(id.getKey())))))
				.toList();
		if (matches.size() > 1) {
			throw new IllegalArgumentException("Config changeset refers to " + path + ", which matches "
					+ matches.size() + " parameter sets");
		}
		return matches.isEmpty() ? null : matches.get(0);
	}

	private static String normalize(String value) {
		return value == null || value.isBlank() || "null".equals(value) ? null : value;
	}

	private static Map<String, String> directParams(Element element) {
		Map<String, String> params = new LinkedHashMap<>();
		for (Element child : children(element)) {
			if (PARAMETER.equals(child.getTagName())) {
				params.put(child.getAttribute("name"), child.getAttribute("value"));
			}
		}
		return params;
	}

	private static List<Element> children(Element parent) {
		List<Element> children = new ArrayList<>();
		for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
			if (node instanceof Element element) {
				children.add(element);
			}
		}
		return children;
	}

	private static void requireTag(Element element, String expected, String path) {
		if (!expected.equals(element.getTagName())) {
			throw new IllegalArgumentException("Expected <" + expected + "> in config changeset at " + path
					+ ", found <" + element.getTagName() + ">");
		}
	}
}
