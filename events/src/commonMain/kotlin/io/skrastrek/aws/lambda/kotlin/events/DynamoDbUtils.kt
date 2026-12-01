package io.skrastrek.aws.lambda.kotlin.events

typealias DynamoDbAttributes = Map<String, DynamoDbAttributeValue>

fun DynamoDbAttributes.boolean(attributeName: String): Boolean = getValue(attributeName).bool!!

fun DynamoDbAttributes.string(attributeName: String): String = getValue(attributeName).s!!

fun DynamoDbAttributes.map(attributeName: String): DynamoDbAttributes = getValue(attributeName).m!!

fun DynamoDbAttributes.nullableString(attributeName: String): String? = get(attributeName)?.s

fun DynamoDbAttributes.nullableMap(attributeName: String): DynamoDbAttributes? = get(attributeName)?.m
